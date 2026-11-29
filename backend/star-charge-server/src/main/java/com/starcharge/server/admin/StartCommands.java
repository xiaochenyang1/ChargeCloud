package com.starcharge.server.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.DeviceHeartbeatController.*;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

@Service
public class StartCommands {
    private static final String VERIFY =
            "UPDATE charge_order SET prior_state=state,state='VERIFYING',reason=? WHERE ";
    private static final String ACTIVE = "state IN ('PENDING_START','CHARGING')";
    private final JdbcTemplate db;
    private final ObjectMapper json;

    StartCommands(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        db.update(VERIFY + ACTIVE, "服务重启，正在核对设备会话");
    }

    void verifyDevice(long device, String reason) {
        db.update(VERIFY + "device_id=? AND " + ACTIVE, reason, device);
    }

    void checkGunStates(long device) {
        db.update(
                VERIFY
                        + "device_id=? AND ((state='CHARGING' AND gun_id IN (SELECT id FROM"
                        + " charge_gun WHERE device_id=? AND gun_status<>'CHARGING')) OR"
                        + " (state='PENDING_START' AND gun_id IN (SELECT id FROM charge_gun WHERE"
                        + " device_id=? AND gun_status<>'IDLE')))",
                "枪位状态与会话不符",
                device,
                device,
                device);
    }

    void checkDeadline(long device, long now) {
        db.update(
                VERIFY
                        + "device_id=? AND state='PENDING_START' AND order_no IN (SELECT order_no"
                        + " FROM charge_start_command WHERE expires_ms<=?)",
                "启动超时，正在核对设备会话",
                device,
                now);
    }

    @Transactional
    public void expire(long device, long now) {
        db.queryForObject("SELECT id FROM charge_device WHERE id=? FOR UPDATE", Long.class, device);
        if (db.update(
                        "UPDATE charge_device SET connection_status='OFFLINE' WHERE id=? AND"
                                + " connection_status='ONLINE' AND"
                                + " heartbeat_until<=CURRENT_TIMESTAMP(3)",
                        device)
                > 0) verifyDevice(device, "设备心跳超时");
        checkDeadline(device, now);
    }

    SignedCommand next(long device, String code, byte[] key, long now) {
        List<ObjectNode> rows =
                db.query(
                        "SELECT"
                            + " o.order_no,o.gun_no,o.state,c.command_id,c.session_id,c.expires_ms,c.acknowledged"
                            + " FROM charge_order o JOIN charge_start_command c ON"
                            + " c.order_no=o.order_no WHERE o.device_id=? AND o.state IN"
                            + " ('PENDING_START','VERIFYING') ORDER BY c.last_dispatch_ms,o.id"
                            + " LIMIT 1",
                        (rs, n) ->
                                json.createObjectNode()
                                        .put("deviceCode", code)
                                        .put("gunNo", rs.getString("gun_no"))
                                        .put("orderNo", rs.getString("order_no"))
                                        .put("commandId", rs.getString("command_id"))
                                        .put("sessionId", rs.getString("session_id"))
                                        .put("expiresAt", rs.getLong("expires_ms"))
                                        .put(
                                                "action",
                                                "PENDING_START".equals(rs.getString("state"))
                                                                && !rs.getBoolean("acknowledged")
                                                                && rs.getLong("expires_ms") > now
                                                        ? "START"
                                                        : "QUERY"),
                        device);
        if (rows.isEmpty()) return null;
        ObjectNode command = rows.get(0);
        db.update(
                "UPDATE charge_start_command SET last_dispatch_ms=?,dispatch_count=dispatch_count+1"
                        + " WHERE command_id=?",
                now,
                command.path("commandId").asText());
        String payload = command.toString();
        return new SignedCommand(
                payload,
                Base64.getEncoder()
                        .encodeToString(
                                DeviceHeartbeats.sign(key, "start-command\n" + code, payload)));
    }

    // The caller holds the device row lock for the gun snapshot and all receipt transitions.
    void apply(long device, Heartbeat heartbeat, long now) {
        StartReceipt r = heartbeat.startReceipt;
        String order = r.orderNo.toString(), command = r.commandId.toString();
        List<Long> matches =
                db.queryForList(
                        "SELECT o.created_ms FROM charge_order o JOIN charge_start_command c ON"
                                + " c.order_no=o.order_no WHERE o.device_id=? AND o.gun_no=? AND"
                                + " o.order_no=? AND c.command_id=? AND c.session_id=?",
                        Long.class,
                        device,
                        r.gunNo,
                        order,
                        command,
                        r.sessionId.toString());
        if (matches.isEmpty()) return;
        String evidence;
        try {
            evidence = json.writeValueAsString(r);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        String hash;
        try {
            hash =
                    new String(
                            org.springframework.security.crypto.codec.Hex.encode(
                                    MessageDigest.getInstance("SHA-256")
                                            .digest(evidence.getBytes(StandardCharsets.UTF_8))));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM charge_start_receipt WHERE command_id=? AND"
                                + " evidence_hash=?",
                        Integer.class,
                        command,
                        hash)
                == 0)
            db.update(
                    "INSERT INTO"
                            + " charge_start_receipt(command_id,evidence_hash,received_ms,evidence)"
                            + " VALUES(?,?,?,?)",
                    command,
                    hash,
                    now,
                    evidence);
        if (r.outcome == Outcome.UNKNOWN) return;
        if (r.outcome == Outcome.RECEIVED) {
            db.update(
                    "UPDATE charge_start_command SET acknowledged=TRUE WHERE command_id=? AND"
                            + " order_no IN (SELECT order_no FROM charge_order WHERE order_no=? AND"
                            + " state IN ('PENDING_START','VERIFYING'))",
                    command,
                    order);
            return;
        }
        if (r.eventAt == null
                || r.eventAt < matches.get(0) - 5000
                || r.eventAt > heartbeat.reportedAt) {
            db.update(VERIFY + "order_no=? AND " + ACTIVE, "设备回执缺少有效事件时间", order);
            return;
        }
        switch (r.outcome) {
            case STARTED:
                if (r.meterKwh == null
                        || !heartbeat.online
                        || heartbeat.guns.get(r.gunNo) != GunState.CHARGING) {
                    db.update(VERIFY + "order_no=? AND " + ACTIVE, "设备启动回执与枪位或电表读数不符", order);
                    return;
                }
                db.update(
                        VERIFY
                                + "order_no=? AND state='CHARGING' AND (started_ms<>? OR"
                                + " start_meter_kwh<>?)",
                        "设备报告的起始时间或读数与原单不符",
                        order,
                        r.eventAt,
                        r.meterKwh);
                db.update(
                        "UPDATE charge_order SET"
                            + " started_ms=COALESCE(started_ms,?),start_meter_kwh=COALESCE(start_meter_kwh,?),state='CHARGING',prior_state=NULL,reason=NULL"
                            + " WHERE order_no=? AND active_gun_id=gun_id AND state IN"
                            + " ('VERIFYING','PENDING_START') AND (started_ms IS NULL OR"
                            + " (started_ms=? AND start_meter_kwh=?))",
                        r.eventAt,
                        r.meterKwh,
                        order,
                        r.eventAt,
                        r.meterKwh);
                break;
            case REJECTED:
                db.update(
                        "UPDATE charge_order SET"
                            + " active_gun_id=NULL,state='CANCELLED',prior_state=NULL,reason=?"
                            + " WHERE order_no=? AND active_gun_id=gun_id AND started_ms IS NULL"
                            + " AND state IN ('PENDING_START','VERIFYING')",
                        r.reason == null ? "设备确认未启动" : r.reason,
                        order);
                break;
            case ENDED:
                db.update(
                        "UPDATE charge_order SET"
                            + " ended_ms=?,end_meter_kwh=?,active_gun_id=NULL,state='AWAITING_REVIEW',prior_state=NULL,reason=?"
                            + " WHERE order_no=? AND active_gun_id=gun_id AND (started_ms IS NULL"
                            + " OR started_ms<=?)",
                        r.eventAt,
                        r.meterKwh,
                        r.reason == null ? "设备确认会话已结束" : r.reason,
                        order,
                        r.eventAt);
                break;
            default:
                break;
        }
    }
}
