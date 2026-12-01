package com.starcharge.server.admin;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@Component
class DeviceReportAuth {
    private final JdbcTemplate db;

    DeviceReportAuth(JdbcTemplate db) {
        this.db = db;
    }

    // Both ingestion paths hold this device lock until their transaction commits.
    Device lockAndVerify(String code, String domain, String signature, String report) {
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
                            + " AND d.heartbeat_until>CURRENT_TIMESTAMP(3)),d.connection_status='ONLINE' FROM charge_device d"
                            + " JOIN operator_tenant t ON t.id=d.tenant_id WHERE d.device_code=?"
                            + " AND t.enabled=TRUE FOR UPDATE",
                        (rs, n) ->
                                new Device(
                                        rs.getLong(1),
                                        rs.getBytes(2),
                                        rs.getLong(3),
                                        rs.getBoolean(4),
                                        rs.getBoolean(5)),
                        code);
        if (devices.isEmpty()) throw unauthorized();
        Device device = devices.get(0);
        if (device.key == null
                || !MessageDigest.isEqual(sign(device.key, domain + code, report), supplied))
            throw unauthorized();
        return device;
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

    static class Device {
        final long id, lastReport;
        final byte[] key;
        final boolean wasOnline;
        final boolean wasMarkedOnline;

        Device(long id, byte[] key, long lastReport, boolean wasOnline, boolean wasMarkedOnline) {
            this.wasOnline = wasOnline;
            this.wasMarkedOnline = wasMarkedOnline;
            this.id = id;
            this.key = key;
            this.lastReport = lastReport;
        }
    }
}
