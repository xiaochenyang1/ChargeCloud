package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.util.*;
import javax.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MembershipLevels {
    private static final int LIMIT = 20;
    private static final String VERSIONS =
            "SELECT v.tenant_id,t.name,v.revision,v.published_ms FROM member_level_version v JOIN operator_tenant t ON t.id=v.tenant_id ";
    private static final RowMapper<LevelGuide> GUIDE =
            (row, index) ->
                    new LevelGuide(
                            row.getString("tenant_id"),
                            row.getString("name"),
                            row.getInt("revision"),
                            row.getLong("published_ms"));
    private final JdbcTemplate db;
    private final OperatorService operators;
    private final Clock clock;

    MembershipLevels(JdbcTemplate db, OperatorService operators, Clock clock) {
        this.db = db;
        this.operators = operators;
        this.clock = clock;
    }

    public static class LevelInput {
        @Schema(required = true, minLength = 1, maxLength = 32)
        public String name;

        @Schema(required = true, type = "integer", minimum = "0", maximum = "1000000000")
        public BigDecimal minGrowth;

        @Schema(required = true, minLength = 1, maxLength = 200)
        public String description;
    }

    public static class PublishLevels {
        @NotNull
        @Pattern(regexp = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
        public String requestId;

        @NotNull
        @Min(0)
        @Max(2147483646)
        @Digits(integer = 10, fraction = 0)
        @Schema(type = "integer", description = "当前已发布版本，首次为 0")
        public BigDecimal expectedRevision;

        @NotNull
        @Size(max = LIMIT)
        @Schema(description = "从低到高的完整列表；空数组撤回公开说明")
        public List<LevelInput> levels;
    }

    public static class LevelDefinition {
        public final int rank, minGrowth;
        public final String name, description;

        LevelDefinition(int rank, String name, int minGrowth, String description) {
            this.rank = rank;
            this.name = name;
            this.minGrowth = minGrowth;
            this.description = description;
        }

        boolean same(LevelDefinition other) {
            return minGrowth == other.minGrowth
                    && name.equals(other.name)
                    && description.equals(other.description);
        }
    }

    public static class LevelGuide {
        public final String tenantId, operatorName;
        public final int revision;

        @Schema(nullable = true, description = "发布时间（Unix 毫秒），尚未发布为空")
        public final Long publishedAt;

        public final List<LevelDefinition> levels = new ArrayList<>();

        LevelGuide(String tenantId, String operatorName, int revision, Long publishedAt) {
            this.tenantId = tenantId;
            this.operatorName = operatorName;
            this.revision = revision;
            this.publishedAt = publishedAt;
        }

        public LevelDefinition atRank(int rank) {
            return rank >= 1 && rank <= levels.size() ? levels.get(rank - 1) : null;
        }

        public LevelDefinition levelFor(BigInteger balance) {
            for (int index = levels.size() - 1; index >= 0; index--) {
                LevelDefinition level = levels.get(index);
                if (balance.compareTo(BigInteger.valueOf(level.minGrowth)) >= 0) return level;
            }
            return null;
        }
    }

    public static class LevelGuidePage {
        public final List<LevelGuide> items;

        @Schema(nullable = true)
        public final String nextAfterId;

        LevelGuidePage(List<LevelGuide> rows, int size) {
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            nextAfterId = more ? items.get(size - 1).tenantId : null;
        }
    }

    private static AdminProblem invalid(String message) {
        return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_MEMBERSHIP_LEVELS", message);
    }

    private static List<LevelDefinition> normalize(List<LevelInput> input) {
        if (input == null || input.size() > LIMIT) throw invalid("每个运营商最多配置 20 个等级");
        List<LevelDefinition> result = new ArrayList<>();
        Set<String> names = new HashSet<>();
        int previous = -1;
        for (LevelInput row : input) {
            if (row == null || row.name == null || row.description == null || row.minGrowth == null)
                throw invalid("请补全每个等级的名称、门槛和说明");
            String name = row.name.trim(), description = row.description.trim();
            if (name.isEmpty() || name.length() > 32 || !names.add(name.toLowerCase(Locale.ROOT)))
                throw invalid("等级名称须为 1–32 个字符，不可重复");
            if (description.isEmpty() || description.length() > 200)
                throw invalid("等级说明须为 1–200 个字符");
            int growth;
            try {
                growth = row.minGrowth.intValueExact();
            } catch (ArithmeticException error) {
                throw invalid("成长值门槛须为 0 至 1000000000 的整数");
            }
            if (growth < 0
                    || growth > 1000000000
                    || (result.isEmpty() && growth != 0)
                    || growth <= previous) throw invalid("首级门槛须为 0，后续门槛须严格递增且不超过 1000000000");
            result.add(new LevelDefinition(result.size() + 1, name, growth, description));
            previous = growth;
        }
        return result;
    }

    private void loadLevels(List<LevelGuide> guides) {
        if (guides.isEmpty()) return;
        Map<String, LevelGuide> byTenant = new HashMap<>();
        List<Object> args = new ArrayList<>();
        for (LevelGuide guide : guides) {
            byTenant.put(guide.tenantId, guide);
            args.add(Long.parseLong(guide.tenantId));
            args.add(guide.revision);
        }
        String keys = String.join(",", Collections.nCopies(guides.size(), "(?,?)"));
        db.query(
                "SELECT tenant_id,position_no,name,min_growth,description FROM member_level_definition WHERE (tenant_id,revision) IN ("
                        + keys
                        + ") ORDER BY tenant_id,position_no",
                row -> {
                    byTenant.get(row.getString("tenant_id"))
                            .levels
                            .add(
                                    new LevelDefinition(
                                            row.getInt("position_no"),
                                            row.getString("name"),
                                            row.getInt("min_growth"),
                                            row.getString("description")));
                },
                args.toArray());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LevelGuide managed(long actor, long tenant) {
        String name = operators.managedName(actor, tenant, false);
        List<LevelGuide> rows =
                db.query(
                        VERSIONS + "WHERE v.tenant_id=? ORDER BY v.revision DESC LIMIT 1",
                        GUIDE,
                        tenant);
        if (rows.isEmpty()) return new LevelGuide(String.valueOf(tenant), name, 0, null);
        loadLevels(rows);
        return rows.get(0);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LevelGuide publish(long actor, long tenant, PublishLevels request) {
        String name = operators.requireOperator(actor, tenant);
        List<LevelDefinition> levels = normalize(request.levels);
        String key = request.requestId.toLowerCase(Locale.ROOT);
        int expected = request.expectedRevision.intValueExact();
        List<LevelGuide> prior =
                db.query(VERSIONS + "WHERE v.tenant_id=? AND v.request_id=?", GUIDE, tenant, key);
        if (!prior.isEmpty()) {
            loadLevels(prior);
            LevelGuide saved = prior.get(0);
            boolean same = saved.revision - 1 == expected && saved.levels.size() == levels.size();
            for (int index = 0; same && index < levels.size(); index++)
                same = levels.get(index).same(saved.levels.get(index));
            if (!same)
                throw new AdminProblem(
                        HttpStatus.CONFLICT, "LEVEL_REQUEST_REUSED", "同一请求号不能发布不同版本或条款");
            return saved;
        }
        int current =
                db.queryForObject(
                        "SELECT COALESCE(MAX(revision),0) FROM member_level_version WHERE tenant_id=?",
                        Integer.class,
                        tenant);
        if (current != expected)
            throw new AdminProblem(
                    HttpStatus.CONFLICT, "LEVEL_REVISION_CHANGED", "等级说明已被更新，请重新读取最新版本");
        int revision = current + 1;
        long published = clock.millis();
        db.update(
                "INSERT INTO member_level_version(tenant_id,revision,request_id,level_count,published_ms) VALUES(?,?,?,?,?)",
                tenant,
                revision,
                key,
                levels.size(),
                published);
        List<Object[]> batch = new ArrayList<>();
        for (LevelDefinition level : levels)
            batch.add(
                    new Object[] {
                        tenant, revision, level.rank, level.name, level.minGrowth, level.description
                    });
        if (!batch.isEmpty())
            db.batchUpdate(
                    "INSERT INTO member_level_definition(tenant_id,revision,position_no,name,min_growth,description) VALUES(?,?,?,?,?,?)",
                    batch);
        operators.audit(
                actor,
                tenant,
                null,
                "MEMBER_LEVEL_PUBLISH",
                null,
                "等级版本 " + revision + " / " + levels.size() + " 级");
        LevelGuide guide = new LevelGuide(String.valueOf(tenant), name, revision, published);
        guide.levels.addAll(levels);
        return guide;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LevelGuidePage catalog(Long tenant, long after, int size) {
        List<Object> args = new ArrayList<>();
        args.add(after);
        if (tenant != null) args.add(tenant);
        args.add(size + 1);
        List<LevelGuide> rows =
                db.query(
                        VERSIONS
                                + "WHERE t.enabled=TRUE AND t.id>?"
                                + (tenant == null ? "" : " AND t.id=?")
                                + " AND v.level_count>0 AND v.revision=(SELECT MAX(latest.revision) FROM member_level_version latest WHERE latest.tenant_id=t.id) ORDER BY t.id LIMIT ?",
                        GUIDE,
                        args.toArray());
        LevelGuidePage page = new LevelGuidePage(rows, size);
        loadLevels(page.items);
        return page;
    }
}
