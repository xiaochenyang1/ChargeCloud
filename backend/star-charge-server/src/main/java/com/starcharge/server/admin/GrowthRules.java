package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import javax.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class GrowthRules {
    private static final String SELECT =
            "SELECT version_no,growth_per_yuan,published_ms FROM member_growth_rule WHERE tenant_id=?";
    private static final RowMapper<GrowthRule> RULE =
            (row, index) ->
                    new GrowthRule(
                            row.getInt("version_no"),
                            row.getInt("growth_per_yuan"),
                            row.getLong("published_ms"));
    private static final GrowthRule UNCONFIGURED = new GrowthRule(0, 0, null);
    private final JdbcTemplate db;
    private final OperatorService operators;
    private final Clock clock;

    GrowthRules(JdbcTemplate db, OperatorService operators, Clock clock) {
        this.db = db;
        this.operators = operators;
        this.clock = clock;
    }

    public static class GrowthRule {
        public final int version, growthPerYuan;

        @Schema(nullable = true, description = "本地发布时间（Unix 毫秒）；未配置为空")
        public final Long publishedAt;

        GrowthRule(int version, int rate, Long publishedAt) {
            this.version = version;
            this.growthPerYuan = rate;
            this.publishedAt = publishedAt;
        }
    }

    public static class GrowthSettings {
        public final String tenantId, operatorName;
        public final GrowthRule current;

        GrowthSettings(long tenant, String name, GrowthRule rule) {
            tenantId = String.valueOf(tenant);
            operatorName = name;
            current = rule;
        }
    }

    public static class PublishGrowthRule {
        @NotNull
        @Pattern(regexp = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
        public String requestId;

        @NotNull
        @Min(0)
        @Max(2147483646)
        @Digits(integer = 10, fraction = 0)
        @Schema(type = "integer", description = "当前版本，首次为 0")
        public BigDecimal expectedVersion;

        @NotNull
        @Min(0)
        @Max(100)
        @Digits(integer = 3, fraction = 0)
        @Schema(type = "integer", description = "每满一元的成长值；0 为暂停")
        public BigDecimal growthPerYuan;
    }

    public GrowthRule current(long tenant) {
        List<GrowthRule> rows =
                db.query(
                        SELECT
                                + " AND EXISTS (SELECT 1 FROM operator_tenant WHERE id=? AND enabled=TRUE) ORDER BY version_no DESC LIMIT 1",
                        RULE,
                        tenant,
                        tenant);
        return rows.isEmpty() ? UNCONFIGURED : rows.get(0);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GrowthSettings managed(long actor, long tenant) {
        return new GrowthSettings(
                tenant, operators.managedName(actor, tenant, false), current(tenant));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GrowthRule publish(long actor, long tenant, PublishGrowthRule request) {
        operators.requireOperator(actor, tenant);
        String key = request.requestId.toLowerCase(Locale.ROOT);
        int expected = request.expectedVersion.intValueExact(),
                rate = request.growthPerYuan.intValueExact();
        List<GrowthRule> rows = db.query(SELECT + " AND request_id=?", RULE, tenant, key);
        if (!rows.isEmpty()) {
            GrowthRule saved = rows.get(0);
            if (saved.version - 1 != expected || saved.growthPerYuan != rate)
                throw new AdminProblem(
                        HttpStatus.CONFLICT, "GROWTH_REQUEST_REUSED", "请求号已用于其他成长值规则");
            return saved;
        }
        if (current(tenant).version != expected)
            throw new AdminProblem(
                    HttpStatus.CONFLICT, "GROWTH_VERSION_CHANGED", "成长值规则已更新，请读取最新版本并核对");
        GrowthRule saved = new GrowthRule(expected + 1, rate, clock.millis());
        db.update(
                "INSERT INTO member_growth_rule(tenant_id,version_no,request_id,growth_per_yuan,published_ms) VALUES(?,?,?,?,?)",
                tenant,
                saved.version,
                key,
                rate,
                saved.publishedAt);
        operators.audit(
                actor,
                tenant,
                null,
                "GROWTH_RULE_PUBLISH",
                null,
                "版本 " + saved.version + " / 每元成长值 " + rate);
        return saved;
    }
}
