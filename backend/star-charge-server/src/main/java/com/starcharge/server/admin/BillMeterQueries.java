package com.starcharge.server.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.DeviceHeartbeatController.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
class BillMeterQueries {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    BillMeterQueries(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    void request(String order, String kind, long at) {
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM charge_bill_meter_query WHERE order_no=? AND kind=?"
                            + " AND reading_ms=?",
                        Integer.class,
                        order,
                        kind,
                        at)
                == 0)
            db.update(
                    "INSERT INTO charge_bill_meter_query(query_id,order_no,kind,reading_ms)"
                        + " VALUES(?,?,?,?)",
                    UUID.randomUUID().toString(),
                    order,
                    kind,
                    at);
    }

    SignedCommand next(long device, String code, byte[] key, long now) {
        List<ObjectNode> rows =
                db.query(
                        "SELECT q.*,o.gun_no,c.session_id,c.command_id FROM charge_bill_meter_query"
                            + " q JOIN charge_order o ON o.order_no=q.order_no JOIN"
                            + " charge_start_command c ON c.order_no=q.order_no WHERE o.device_id=?"
                            + " AND o.state='AWAITING_REVIEW' AND o.review_at=q.reading_ms AND"
                            + " o.review_kind=q.kind AND q.result='PENDING' AND q.last_sent_ms<=?"
                            + " ORDER BY q.last_sent_ms,o.id LIMIT 1",
                        (rs, i) ->
                                json.createObjectNode()
                                        .put("action", "QUERY_READING")
                                        .put("deviceCode", code)
                                        .put("gunNo", rs.getString("gun_no"))
                                        .put("orderNo", rs.getString("order_no"))
                                        .put("sessionId", rs.getString("session_id"))
                                        .put("startCommandId", rs.getString("command_id"))
                                        .put("commandId", rs.getString("query_id"))
                                        .put("readingAt", rs.getLong("reading_ms"))
                                        .put("kind", rs.getString("kind"))
                                        .put("expiresAt", now + 60000),
                        device,
                        now - 10000);
        if (rows.isEmpty()) return null;
        ObjectNode cmd = rows.get(0);
        db.update(
                "UPDATE charge_bill_meter_query SET last_sent_ms=? WHERE query_id=?",
                now,
                cmd.get("commandId").asText());
        String payload = cmd.toString();
        return new SignedCommand(
                payload,
                Base64.getEncoder()
                        .encodeToString(
                                DeviceReportAuth.sign(key, "bill-reading\n" + code, payload)));
    }

    void accept(long device, BillReading r, long now) {
        String order = r.orderNo.toString();
        List<String> states =
                db.queryForList(
                        "SELECT o.state FROM charge_order o JOIN charge_start_command c ON"
                            + " c.order_no=o.order_no WHERE o.device_id=? AND o.order_no=? AND"
                            + " o.gun_no=? AND c.session_id=? FOR UPDATE",
                        String.class,
                        device,
                        order,
                        r.gunNo,
                        r.sessionId.toString());
        if (states.isEmpty() || !"AWAITING_REVIEW".equals(states.get(0))) return;
        int changed =
                db.update(
                        "UPDATE charge_bill_meter_query SET result=?,meter_kwh=?,received_ms=?"
                            + " WHERE query_id=? AND order_no=? AND reading_ms=? AND"
                            + " result='PENDING'",
                        r.meterKwh == null ? "UNAVAILABLE" : "FOUND",
                        r.meterKwh,
                        now,
                        r.commandId.toString(),
                        order,
                        r.readingAt);
        if (changed == 1 && r.meterKwh != null)
            db.update("UPDATE charge_order SET billing_issue=NULL WHERE order_no=?", order);
    }
}
