package com.starcharge.server.admin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

@Service
public class StopCommands {
    private final JdbcTemplate db;
    private final Clock clock;
    private final long validityMs;

    StopCommands(
            JdbcTemplate db, Clock clock, @Value("${DEVICE_STOP_TIMEOUT_SECONDS:60}") int seconds) {
        if (seconds < 1 || seconds > 3600)
            throw new IllegalArgumentException("停充指令有效期须在 1 至 3600 秒之间");
        this.db = db;
        this.clock = clock;
        this.validityMs = seconds * 1000L;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void request(long owner, String order) {
        List<Long> devices =
                db.queryForList(
                        "SELECT device_id FROM charge_order WHERE owner_id=? AND order_no=?",
                        Long.class,
                        owner,
                        order);
        if (devices.isEmpty()) throw AdminProblem.notFound();
        // Heartbeats and stop requests serialize on the same device before changing the order.
        boolean online =
                db.queryForObject(
                        "SELECT (connection_status='ONLINE' AND"
                                + " COALESCE(heartbeat_until>CURRENT_TIMESTAMP(3),FALSE)) FROM"
                                + " charge_device WHERE id=? FOR UPDATE",
                        Boolean.class,
                        devices.get(0));
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM charge_stop_command WHERE order_no=?",
                        Integer.class,
                        order)
                > 0) return;
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM charge_order WHERE order_no=? AND"
                                + " active_gun_id=gun_id AND started_ms IS NOT NULL AND state IN"
                                + " ('CHARGING','VERIFYING')",
                        Integer.class,
                        order)
                == 0)
            throw new AdminProblem(HttpStatus.CONFLICT, "ORDER_NOT_CHARGING", "当前订单无法发起停充");
        if (online)
            db.update(
                    "UPDATE charge_order SET state='STOPPING' WHERE order_no=? AND"
                            + " state='CHARGING'",
                    order);
        else
            db.update(
                    "UPDATE charge_order SET"
                        + " state='VERIFYING',prior_state='CHARGING',reason='设备离线，等待核实后停充' WHERE"
                        + " order_no=? AND state='CHARGING'",
                    order);
        long now = clock.millis();
        db.update(
                "INSERT INTO charge_stop_command(command_id,order_no,requested_ms,expires_ms)"
                        + " VALUES(?,?,?,?)",
                UUID.randomUUID().toString(),
                order,
                now,
                now + validityMs);
    }

    void resume(String order, long now) {
        db.update(
                "UPDATE charge_stop_command SET acknowledged=FALSE,expires_ms=? WHERE order_no=?"
                        + " AND completed_ms IS NULL",
                now + validityMs,
                order);
    }
}
