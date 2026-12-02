package com.starcharge.server.owner;

import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.common.ChargingOrderEvents;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OwnerMessages {
    private static final String EVENTS = " FROM (" + ChargingOrderEvents.forOwner(false) + ") events";
    private static final String INBOX = EVENTS + " LEFT JOIN owner_message_read seen"
            + " ON seen.owner_id=:owner AND seen.event_kind=events.kind AND seen.source_id=events.source_id";
    private static final String KEY = " owner_id=:owner AND event_kind=:kind AND source_id=:sourceId";

    private final NamedParameterJdbcTemplate db;
    private final Clock clock;

    OwnerMessages(NamedParameterJdbcTemplate db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    public enum MessageKind { CHARGING_STARTED, CHARGING_ENDED, PAYMENT, REFUND }

    public static class OwnerMessage {
        public final MessageKind kind;
        @Schema(description = "同一消息类型下的记录编号；以字符串传递")
        public final String sourceId;
        public final String orderNo, stationName;
        @Schema(description = "启动、结束或资金入账时间，Unix 毫秒")
        public final long occurredAt;
        @Schema(nullable = true, description = "首次标记已读的 Unix 毫秒，未读为空")
        public final Long readAt;
        @Schema(nullable = true, description = "已入账金额，元，两位小数字符串；非资金消息为空")
        public final String amount;

        OwnerMessage(ResultSet row) throws SQLException {
            kind = MessageKind.valueOf(row.getString("kind"));
            sourceId = row.getString("source_id");
            orderNo = row.getString("reference_no");
            stationName = row.getString("subject");
            occurredAt = row.getLong("event_ms");
            readAt = row.getObject("read_ms", Long.class);
            BigDecimal money = row.getBigDecimal("amount");
            amount = money == null ? null : money.setScale(2).toPlainString();
        }
    }

    public static class OwnerMessagePage {
        public final List<OwnerMessage> items;
        public final long unreadCount;
        @Schema(nullable = true, description = "原样传给下一页的 cursor；末页为空")
        public final String nextCursor;

        OwnerMessagePage(List<OwnerMessage> rows, int size, long unreadCount) {
            this.unreadCount = unreadCount;
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            OwnerMessage last = more ? items.get(size - 1) : null;
            nextCursor = last == null ? null : last.occurredAt + ":" + last.kind.name() + ":" + last.sourceId;
        }
    }

    public static class OwnerMessageRead {
        public final long readAt;

        OwnerMessageRead(long readAt) {
            this.readAt = readAt;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OwnerMessagePage list(long owner, String cursor, int size) {
        MapSqlParameterSource args = new MapSqlParameterSource("owner", owner).addValue("fetch", size + 1);
        String scope = "";
        if (cursor != null) {
            bindCursor(cursor, args);
            scope = " WHERE (events.event_ms,events.kind,events.source_id)<(:time,:kind,:sourceId)";
        }
        long unread = db.queryForObject("SELECT COUNT(*)" + INBOX + " WHERE seen.read_ms IS NULL", args, Long.class);
        List<OwnerMessage> rows = db.query("SELECT events.*,seen.read_ms" + INBOX + scope
                + " ORDER BY events.event_ms DESC,events.kind DESC,events.source_id DESC LIMIT :fetch", args,
                (row, index) -> new OwnerMessage(row));
        return new OwnerMessagePage(rows, size, unread);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OwnerMessageRead markRead(long owner, MessageKind kind, long sourceId) {
        MapSqlParameterSource args = new MapSqlParameterSource("owner", owner)
                .addValue("kind", kind.name()).addValue("sourceId", sourceId);
        if (db.queryForList("SELECT 1" + EVENTS + " WHERE events.kind=:kind AND events.source_id=:sourceId LIMIT 1",
                args, Integer.class).isEmpty()) {
            throw new AdminProblem(HttpStatus.NOT_FOUND, "MESSAGE_NOT_FOUND", "消息不存在");
        }
        args.addValue("readAt", clock.millis());
        db.update("INSERT INTO owner_message_read(owner_id,event_kind,source_id,read_ms)"
                + " VALUES(:owner,:kind,:sourceId,:readAt) ON DUPLICATE KEY UPDATE read_ms=read_ms", args);
        return new OwnerMessageRead(db.queryForObject("SELECT read_ms FROM owner_message_read WHERE" + KEY, args, Long.class));
    }

    private static void bindCursor(String cursor, MapSqlParameterSource args) {
        String[] parts = cursor.split(":", -1);
        try {
            if (parts.length == 3 && parts[0].matches("[0-9]{1,19}") && parts[2].matches("[1-9][0-9]{0,18}")) {
                args.addValue("time", Long.parseLong(parts[0]))
                        .addValue("kind", MessageKind.valueOf(parts[1]).name())
                        .addValue("sourceId", Long.parseLong(parts[2]));
                return;
            }
        } catch (IllegalArgumentException invalid) {
            throw invalidCursor();
        }
        throw invalidCursor();
    }

    private static AdminProblem invalidCursor() {
        return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_MESSAGE_CURSOR", "消息游标无效，请从第一页重新查询");
    }
}
