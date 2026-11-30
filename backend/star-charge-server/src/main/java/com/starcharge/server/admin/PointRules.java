package com.starcharge.server.admin;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import javax.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PointRules {
    private static final String SELECT =
            "SELECT id,version_no,points_per_yuan,published_ms,effective_ms FROM member_point_rule WHERE tenant_id=?";
    private static final RowMapper<PointRuleVersion> RULE =
            (row, index) ->
                    new PointRuleVersion(
                            row.getLong("id"),
                            row.getInt("version_no"),
                            row.getInt("points_per_yuan"),
                            row.getLong("published_ms"),
                            row.getLong("effective_ms"));
    private static final PointRuleVersion DEFAULT = new PointRuleVersion(null, 0, 1, null, null);
    private final JdbcTemplate db;
    private final OperatorService operators;
    private final Clock clock;

    PointRules(JdbcTemplate db, OperatorService operators, Clock clock) {
        this.db = db;
        this.operators = operators;
        this.clock = clock;
    }

    public static class PublishPointRule {
        @NotNull
        @Pattern(regexp = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
        public String requestId;

        @NotNull
        @Min(0)
        @Max(2147483646)
        @Digits(integer = 10, fraction = 0)
        @Schema(type = "integer", format = "int32", description = "当前最新发布版本，未配置为 0")
        public BigDecimal expectedVersion;

        @NotNull
        @Min(0)
        @Max(100)
        @Digits(integer = 3, fraction = 0)
        @Schema(type = "integer", format = "int32", description = "每满一元的积分，0 为暂停发分")
        public BigDecimal pointsPerYuan;

        @Min(1)
        @Digits(integer = 13, fraction = 0)
        @Schema(
                type = "integer",
                format = "int64",
                nullable = true,
                description = "未来的 Unix 毫秒时间；省略或空为立即生效")
        public BigDecimal effectiveAt;
    }

    public static class PointRuleVersion {
        @JsonIgnore public final Long id;
        public final int version, pointsPerYuan;
        @Schema(nullable = true)
        public final Long publishedAt, effectiveAt;

        PointRuleVersion(
                Long id, int version, int pointsPerYuan, Long publishedAt, Long effectiveAt) {
            this.id = id;
            this.version = version;
            this.pointsPerYuan = pointsPerYuan;
            this.publishedAt = publishedAt;
            this.effectiveAt = effectiveAt;
        }
    }

    public static class PointRulePage {
        public final String operatorName;
        public final long asOf;
        public final int latestVersion;
        public final PointRuleVersion current;
        public final List<PointRuleVersion> items;

        @Schema(nullable = true)
        public final Integer nextBeforeVersion;

        PointRulePage(
                String name,
                long now,
                int latest,
                PointRuleVersion current,
                List<PointRuleVersion> rows,
                int size) {
            this.operatorName = name;
            this.asOf = now;
            this.latestVersion = latest;
            this.current = current;
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            nextBeforeVersion = more ? items.get(size - 1).version : null;
        }
    }

    public PointRuleVersion effective(long tenant, long at) {
        List<PointRuleVersion> rows =
                db.query(
                        SELECT
                                + " AND effective_ms<=? ORDER BY effective_ms DESC,version_no DESC LIMIT 1",
                        RULE,
                        tenant,
                        at);
        return rows.isEmpty() ? DEFAULT : rows.get(0);
    }

    private int latest(long tenant) {
        return db.queryForObject(
                "SELECT COALESCE(MAX(version_no),0) FROM member_point_rule WHERE tenant_id=?",
                Integer.class,
                tenant);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PointRulePage list(long actor, long tenant, Integer before, int size) {
        String name =
                operators.access(actor).managedOperators.stream()
                        .filter(operator -> operator.id.equals(String.valueOf(tenant)))
                        .findFirst()
                        .orElseThrow(AdminProblem::notFound)
                        .name;
        long now = clock.millis();
        List<PointRuleVersion> rows =
                db.query(
                        SELECT + " AND version_no<? ORDER BY version_no DESC LIMIT ?",
                        RULE,
                        tenant,
                        before == null ? (long) Integer.MAX_VALUE + 1 : before.longValue(),
                        size + 1);
        return new PointRulePage(name, now, latest(tenant), effective(tenant, now), rows, size);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PointRuleVersion publish(long actor, long tenant, PublishPointRule terms) {
        operators.requireOperator(actor, tenant);
        String key = terms.requestId.toLowerCase(Locale.ROOT);
        int expected = terms.expectedVersion.intValueExact(),
                rate = terms.pointsPerYuan.intValueExact();
        Long scheduled = terms.effectiveAt == null ? null : terms.effectiveAt.longValueExact();
        List<PointRuleVersion> saved = db.query(SELECT + " AND request_id=?", RULE, tenant, key);
        if (!saved.isEmpty()) {
            PointRuleVersion prior = saved.get(0);
            Long priorSchedule =
                    prior.effectiveAt.equals(prior.publishedAt) ? null : prior.effectiveAt;
            if (prior.version - 1 != expected
                    || prior.pointsPerYuan != rate
                    || !Objects.equals(priorSchedule, scheduled))
                throw new AdminProblem(
                        HttpStatus.CONFLICT, "POINT_RULE_REQUEST_REUSED", "该请求号已用于不同的积分规则");
            return prior;
        }
        if (latest(tenant) != expected)
            throw new AdminProblem(HttpStatus.CONFLICT, "POINT_RULE_CHANGED", "规则已更新，请刷新后再发布");
        long now = clock.millis();
        if (scheduled != null && scheduled <= now)
            throw new AdminProblem(HttpStatus.BAD_REQUEST, "POINT_RULE_TIME", "指定生效时间必须晚于当前时间");
        if (scheduled != null
                && !db.queryForList(
                                "SELECT id FROM member_point_rule WHERE tenant_id=? AND effective_ms=?",
                                Long.class,
                                tenant,
                                scheduled)
                        .isEmpty())
            throw new AdminProblem(
                    HttpStatus.CONFLICT, "POINT_RULE_TIME_TAKEN", "该生效时间已有规则，请选择其他时间");
        long effective = scheduled == null ? now : scheduled;
        int version = expected + 1;
        db.update(
                "INSERT INTO member_point_rule(tenant_id,version_no,request_id,points_per_yuan,published_ms,effective_ms) VALUES(?,?,?,?,?,?)",
                tenant,
                version,
                key,
                rate,
                now,
                effective);
        operators.audit(
                actor,
                tenant,
                null,
                "POINT_RULE_PUBLISH",
                null,
                "积分规则版本 " + version + "，每满一元 " + rate + " 分，生效毫秒 " + effective);
        return db.queryForObject(SELECT + " AND version_no=?", RULE, tenant, version);
    }
}
