package com.starcharge.server.admin;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.*;
import javax.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MembershipPlans {
    private static final String SELECT =
            "SELECT p.id,p.tenant_id,t.name AS operator_name,p.name,p.price,p.duration_days,p.benefits,p.gift_points,p.published,p.revision FROM member_plan p JOIN operator_tenant t ON t.id=p.tenant_id ";
    private static final RowMapper<MemberPlan> PLAN =
            (rs, n) -> {
                MemberPlan p = new MemberPlan();
                p.id = rs.getString("id");
                p.tenantId = rs.getString("tenant_id");
                p.operatorName = rs.getString("operator_name");
                p.name = rs.getString("name");
                p.price = rs.getBigDecimal("price");
                p.durationDays = rs.getInt("duration_days");
                p.benefits = rs.getString("benefits");
                p.giftPoints = rs.getInt("gift_points");
                p.published = rs.getBoolean("published");
                p.revision = rs.getInt("revision");
                return p;
            };
    private final JdbcTemplate db;
    private final OperatorService operators;

    MembershipPlans(JdbcTemplate db, OperatorService operators) {
        this.db = db;
        this.operators = operators;
    }

    public static class PlanTerms {
        @NotBlank
        @Size(max = 64)
        public String name;

        @NotNull
        @DecimalMin("0.01")
        @Digits(integer = 8, fraction = 2)
        public BigDecimal price;

        @NotNull
        @Min(1)
        @Max(Integer.MAX_VALUE)
        @Digits(integer = 10, fraction = 0)
        @Schema(type = "integer", format = "int32")
        public BigDecimal durationDays;

        @NotBlank
        @Size(max = 1000)
        public String benefits;

        @Min(0)
        @Max(1000000)
        @Digits(integer = 7, fraction = 0)
        @Schema(
                type = "integer",
                format = "int32",
                nullable = true,
                description = "每张已付款购买单的固定赠分。省略或空：创建为 0，编辑保留原值。")
        public BigDecimal giftPoints;

        int giftOr(int fallback) {
            return giftPoints == null ? fallback : giftPoints.intValueExact();
        }

        boolean matches(MemberPlan p, int gift) {
            return name.trim().equals(p.name)
                    && price.compareTo(p.price) == 0
                    && durationDays.intValueExact() == p.durationDays
                    && benefits.trim().equals(p.benefits)
                    && gift == p.giftPoints;
        }
    }

    public static class NewMemberPlan extends PlanTerms {
        @NotNull
        @Pattern(regexp = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
        public String requestId;
    }

    public static class MemberPlan {
        public String id, tenantId, operatorName, name, benefits;

        @Schema(type = "string", example = "19.90", description = "人民币元，两位小数")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public BigDecimal price;

        public int durationDays, revision;

        @Schema(description = "每次开通或续费成功的固定赠分；0 为不赠送")
        public int giftPoints;

        public boolean published;
    }

    public static class MemberPlanPage {
        public final List<MemberPlan> items;

        @Schema(nullable = true)
        public final String nextAfterId;

        MemberPlanPage(List<MemberPlan> rows, int size) {
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            nextAfterId = more ? items.get(size - 1).id : null;
        }
    }

    public static class CatalogOperator {
        public final String id, name;

        CatalogOperator(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    public static class MemberCatalog extends MemberPlanPage {
        public final List<CatalogOperator> operators;

        MemberCatalog(List<MemberPlan> rows, int size, List<CatalogOperator> operators) {
            super(rows, size);
            this.operators = operators;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MemberCatalog catalog(Long tenant, long after, int size) {
        List<CatalogOperator> available =
                db.query(
                        "SELECT t.id,t.name FROM operator_tenant t WHERE t.enabled=TRUE AND EXISTS (SELECT 1 FROM member_plan p WHERE p.tenant_id=t.id AND p.published=TRUE) ORDER BY t.id",
                        (rs, n) -> new CatalogOperator(rs.getString(1), rs.getString(2)));
        String sql = SELECT + "WHERE p.published=TRUE AND t.enabled=TRUE AND p.id>?";
        List<Object> args = new ArrayList<>();
        args.add(after);
        if (tenant != null) {
            sql += " AND p.tenant_id=?";
            args.add(tenant);
        }
        args.add(size + 1);
        return new MemberCatalog(
                db.query(sql + " ORDER BY p.id LIMIT ?", PLAN, args.toArray()), size, available);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MemberPlanPage managed(long actor, long tenant, long after, int size) {
        if (operators.access(actor).managedOperators.stream()
                .noneMatch(o -> o.id.equals(String.valueOf(tenant)))) throw AdminProblem.notFound();
        return new MemberPlanPage(
                db.query(
                        SELECT + "WHERE p.tenant_id=? AND p.id>? ORDER BY p.id LIMIT ?",
                        PLAN,
                        tenant,
                        after,
                        size + 1),
                size);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MemberPlan create(long actor, long tenant, NewMemberPlan terms) {
        operators.requireOperator(actor, tenant);
        String request = terms.requestId.toLowerCase(Locale.ROOT);
        String lookup = SELECT + "WHERE p.tenant_id=? AND p.request_id=?";
        List<MemberPlan> existing = db.query(lookup, PLAN, tenant, request);
        if (!existing.isEmpty()) {
            MemberPlan plan = existing.get(0);
            if (!terms.matches(plan, terms.giftOr(0)))
                throw new AdminProblem(
                        HttpStatus.CONFLICT, "PLAN_REQUEST_REUSED", "此创建请求已保存，请刷新套餐列表");
            return plan;
        }
        db.update(
                "INSERT INTO member_plan(tenant_id,request_id,name,price,duration_days,benefits,gift_points) VALUES(?,?,?,?,?,?,?)",
                tenant,
                request,
                terms.name.trim(),
                terms.price,
                terms.durationDays.intValueExact(),
                terms.benefits.trim(),
                terms.giftOr(0));
        MemberPlan plan = db.queryForObject(lookup, PLAN, tenant, request);
        audit(actor, tenant, plan, "MEMBER_PLAN_CREATE");
        return plan;
    }

    private MemberPlan current(long tenant, long id) {
        List<MemberPlan> rows =
                db.query(SELECT + "WHERE p.tenant_id=? AND p.id=?", PLAN, tenant, id);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        return rows.get(0);
    }
    // requireOperator also locks the authorized tenant until this write and its audit commit.
    private MemberPlan forChange(long actor, long tenant, long id, int revision) {
        operators.requireOperator(actor, tenant);
        MemberPlan plan = current(tenant, id);
        if (plan.revision != revision)
            throw new AdminProblem(HttpStatus.CONFLICT, "PLAN_CHANGED", "套餐已被更新，请刷新后重新编辑");
        return plan;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MemberPlan edit(long actor, long tenant, long id, int revision, PlanTerms terms) {
        MemberPlan plan = forChange(actor, tenant, id, revision);
        int gift = terms.giftOr(plan.giftPoints);
        if (terms.matches(plan, gift)) return plan;
        db.update(
                "UPDATE member_plan SET name=?,price=?,duration_days=?,benefits=?,gift_points=?,revision=revision+1 WHERE tenant_id=? AND id=?",
                terms.name.trim(),
                terms.price,
                terms.durationDays.intValueExact(),
                terms.benefits.trim(),
                gift,
                tenant,
                id);
        MemberPlan saved = current(tenant, id);
        audit(actor, tenant, saved, "MEMBER_PLAN_EDIT");
        return saved;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MemberPlan publish(long actor, long tenant, long id, int revision, boolean published) {
        MemberPlan plan = forChange(actor, tenant, id, revision);
        if (plan.published == published) return plan;
        db.update(
                "UPDATE member_plan SET published=?,revision=revision+1 WHERE tenant_id=? AND id=?",
                published,
                tenant,
                id);
        MemberPlan saved = current(tenant, id);
        audit(actor, tenant, saved, published ? "MEMBER_PLAN_PUBLISH" : "MEMBER_PLAN_WITHDRAW");
        return saved;
    }

    private void audit(long actor, long tenant, MemberPlan plan, String action) {
        operators.audit(
                actor, tenant, null, action, null, "套餐 " + plan.id + " / 版本 " + plan.revision);
    }
}
