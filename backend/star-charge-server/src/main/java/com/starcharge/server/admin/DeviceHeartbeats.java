package com.starcharge.server.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.admin.DeviceHeartbeatController.Heartbeat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.validation.Validator;

@Service
public class DeviceHeartbeats {
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final OperatorService operators;
    private final ObjectMapper json;
    private final Validator validator;
    private final Clock clock;
    private final int timeout;
    private final StartCommands commands;
    private final SecureRandom random = new SecureRandom();

    DeviceHeartbeats(
            JdbcTemplate db,
            AdminStationService stations,
            OperatorService operators,
            ObjectMapper json,
            Validator validator,
            StartCommands commands,
            Clock clock,
            @Value("${DEVICE_HEARTBEAT_TIMEOUT_SECONDS:45}") int timeout) {
        this.db = db;
        this.stations = stations;
        this.operators = operators;
        this.json = json;
        this.validator = validator;
        this.commands = commands;
        this.clock = clock;
        this.timeout = timeout;
        if (timeout < 1 || timeout > 3600)
            throw new IllegalArgumentException("心跳超时须在 1 至 3600 秒之间");
    }

    @Transactional
    public String rotate(long actor, long stationId, long deviceId) {
        AdminStation station = stations.writable(actor, stationId);
        byte[] key = new byte[32];
        random.nextBytes(key);
        int updated =
                db.update(
                        "UPDATE charge_device SET"
                            + " heartbeat_key=?,connection_status='OFFLINE',last_report_ms=NULL,last_heartbeat_at=NULL,heartbeat_until=NULL"
                            + " WHERE station_id=? AND id=?",
                        key,
                        stationId,
                        deviceId);
        if (updated == 0) throw AdminProblem.notFound();
        db.update("UPDATE charge_gun SET gun_status='UNKNOWN' WHERE device_id=?", deviceId);
        commands.verifyDevice(deviceId, "设备密钥已轮换");
        operators.audit(
                actor,
                station.tenantId,
                stationId,
                "DEVICE_KEY_ROTATE",
                null,
                String.valueOf(deviceId));
        return Base64.getEncoder().encodeToString(key);
    }

    @Transactional
    public DeviceHeartbeatController.HeartbeatReceipt accept(
            String code, String signature, String report) {
        byte[] supplied;
        if (signature == null || signature.length() != 44) throw unauthorized();
        try {
            supplied = Base64.getDecoder().decode(signature);
        } catch (IllegalArgumentException e) {
            throw unauthorized();
        }
        List<Device> devices =
                db.query(
                        "SELECT d.id,d.heartbeat_key,d.last_report_ms,(d.connection_status='ONLINE'"
                            + " AND d.heartbeat_until>CURRENT_TIMESTAMP(3)) FROM charge_device d"
                            + " JOIN operator_tenant t ON t.id=d.tenant_id WHERE d.device_code=?"
                            + " AND t.enabled=TRUE FOR UPDATE",
                        (rs, n) ->
                                new Device(
                                        rs.getLong(1),
                                        rs.getBytes(2),
                                        rs.getLong(3),
                                        rs.getBoolean(4)),
                        code);
        if (devices.isEmpty()) throw unauthorized();
        Device device = devices.get(0);
        if (device.key == null || !MessageDigest.isEqual(sign(device.key, code, report), supplied))
            throw unauthorized();
        Heartbeat event;
        try {
            event = json.readValue(report, Heartbeat.class);
        } catch (JsonProcessingException e) {
            throw invalid("心跳格式有误");
        }
        if (event == null
                || !validator.validate(event).isEmpty()
                || (!event.online && !event.guns.isEmpty())) throw invalid("请检查时间、在线标记和枪位状态");
        if (event.reportedAt <= device.lastReport)
            return new DeviceHeartbeatController.HeartbeatReceipt(false, null);
        long now = clock.millis();
        if (event.reportedAt <= now - timeout * 1000L || event.reportedAt > now + 5000)
            throw invalid("设备心跳已过期或设备时钟超前");
        List<String> registered =
                db.queryForList(
                        "SELECT gun_no FROM charge_gun WHERE device_id=? FOR UPDATE",
                        String.class,
                        device.id);
        if (!registered.containsAll(event.guns.keySet())) throw invalid("上报包含未登记的枪号");
        db.update("UPDATE charge_gun SET gun_status='UNKNOWN' WHERE device_id=?", device.id);
        event.guns.forEach(
                (gun, state) ->
                        db.update(
                                "UPDATE charge_gun SET gun_status=? WHERE device_id=? AND gun_no=?",
                                state.name(),
                                device.id,
                                gun));
        db.update(
                "UPDATE charge_device SET"
                    + " connection_status=?,last_report_ms=?,last_heartbeat_at=CURRENT_TIMESTAMP(3),heartbeat_until=TIMESTAMPADD(SECOND,?,CURRENT_TIMESTAMP(3))"
                    + " WHERE id=?",
                event.online ? "ONLINE" : "OFFLINE",
                event.reportedAt,
                timeout,
                device.id);
        if (!device.wasOnline || !event.online) commands.verifyDevice(device.id, "设备连接中断");
        commands.checkDeadline(device.id, now);
        commands.checkGunStates(device.id);
        if (event.startReceipt != null) commands.apply(device.id, event, now);
        return new DeviceHeartbeatController.HeartbeatReceipt(
                true, event.online ? commands.next(device.id, code, device.key, now) : null);
    }

    @Scheduled(fixedDelay = 5000)
    public void expire() {
        long now = clock.millis();
        List<Long> devices =
                db.queryForList(
                        "SELECT id FROM charge_device WHERE connection_status='ONLINE' AND"
                            + " heartbeat_until<=CURRENT_TIMESTAMP(3) UNION SELECT o.device_id FROM"
                            + " charge_order o JOIN charge_start_command c ON c.order_no=o.order_no"
                            + " WHERE o.state='PENDING_START' AND c.expires_ms<=?",
                        Long.class,
                        now);
        for (long device : devices) commands.expire(device, now);
    }

    static byte[] sign(byte[] key, String code, String report) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal((code + "\n" + report).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static AdminProblem unauthorized() {
        return new AdminProblem(HttpStatus.UNAUTHORIZED, "DEVICE_AUTH_FAILED", "设备身份校验失败");
    }

    private static AdminProblem invalid(String message) {
        return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_HEARTBEAT", message);
    }

    private static class Device {
        final long id, lastReport;
        final byte[] key;
        final boolean wasOnline;

        Device(long id, byte[] key, long lastReport, boolean wasOnline) {
            this.wasOnline = wasOnline;
            this.id = id;
            this.key = key;
            this.lastReport = lastReport;
        }
    }
}
