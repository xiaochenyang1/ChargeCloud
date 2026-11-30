package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.MembershipLevels;
import com.starcharge.server.admin.MembershipLevels.*;
import com.starcharge.server.security.AdminTokens;
import com.starcharge.server.security.OwnerTokens;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
        properties = {
            "spring.datasource.url=${LEVELS_IT_DB_URL:jdbc:h2:mem:membershipLevels;MODE=MySQL;DB_CLOSE_DELAY=-1}",
            "spring.datasource.username=${LEVELS_IT_DB_USER:sa}",
            "spring.datasource.password=${LEVELS_IT_DB_PASSWORD:}",
            "billing.worker.enabled=false",
            "refund.reconciliation-cron=-",
            "payment.reconciliation-cron=-"
        })
@AutoConfigureMockMvc
class MembershipLevelsTest {
    static final String PUBLIC = "/api/v1/membership-levels";
    @Autowired MembershipLevels service;
    @Autowired TransactionTemplate transactions;
    @Autowired MockMvc http;
    @Autowired AdminTokens tokens;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    long actor, other, tenant;
    String managed, auth;

    @BeforeAll
    static void seed(@Autowired DataSource source) {
        new ResourceDatabasePopulator(
                        new ClassPathResource("fixtures/demo.sql"),
                        new ClassPathResource("fixtures/demo_admin.sql"))
                .execute(source);
    }

    @BeforeEach
    void scope() {
        actor =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        other =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_b'", Long.class);
        tenant = newTenant(actor);
        auth = "Bearer " + tokens.issue(actor);
        managed = "/api/v1/admin/operators/" + tenant + "/membership-levels";
    }

    long newTenant(long admin) {
        String code = UUID.randomUUID().toString();
        db.update("INSERT INTO operator_tenant(tenant_code,name) VALUES(?,'等级测试')", code);
        long created =
                db.queryForObject(
                        "SELECT id FROM operator_tenant WHERE tenant_code=?", Long.class, code);
        grant(admin, created, "OPERATOR_ADMIN");
        return created;
    }

    void grant(long admin, long scope, String role) {
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", admin, scope);
        db.update(
                "INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code=?",
                admin,
                scope,
                role);
    }

    static LevelInput level(String name, int growth) {
        LevelInput input = new LevelInput();
        input.name = name;
        input.minGrowth = BigDecimal.valueOf(growth);
        input.description = " 条款 " + growth + " ";
        return input;
    }

    static PublishLevels terms(int expected, LevelInput... levels) {
        PublishLevels request = new PublishLevels();
        request.expectedRevision = BigDecimal.valueOf(expected);
        request.requestId = UUID.randomUUID().toString();
        request.levels = Arrays.asList(levels);
        return request;
    }

    ResultActions putBody(Object body, String authorization) throws Exception {
        return http.perform(
                put(managed)
                        .header("Authorization", authorization)
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(body)));
    }

    int audits() {
        return db.queryForObject(
                "SELECT COUNT(*) FROM sys_operation_log WHERE tenant_id=? AND operation='MEMBER_LEVEL_PUBLISH'",
                Integer.class,
                tenant);
    }

    @Test
    @Transactional
    void personalLevelsRequireAnOwnerAndOnlyPageLatestPublicOperators(@Autowired OwnerTokens owners)
            throws Exception {
        String path = "/api/v1/owners/membership-levels";
        db.update("INSERT INTO charge_owner(phone,password_hash) VALUES('13827000001','fixture')");
        long owner =
                db.queryForObject(
                        "SELECT id FROM charge_owner WHERE phone='13827000001'", Long.class);
        String bearer = "Bearer " + owners.issue(owner);
        http.perform(get(path)).andExpect(status().isUnauthorized());
        http.perform(get(path).header("Authorization", auth)).andExpect(status().isUnauthorized());
        for (String invalid : Arrays.asList("tenantId=0", "afterId=-1", "size=0", "size=21"))
            http.perform(get(path + "?" + invalid).header("Authorization", bearer))
                    .andExpect(status().isBadRequest());
        http.perform(
                        get(path)
                                .header("Authorization", bearer)
                                .param("tenantId", String.valueOf(tenant)))
                .andExpect(jsonPath("$.data.items").isEmpty());
        long second = newTenant(other);
        service.publish(actor, tenant, terms(0, level("起步", 0), level("白银", 10)));
        service.publish(other, second, terms(0, level("单一级", 0)));
        http.perform(
                        get(path)
                                .header("Authorization", bearer)
                                .param("afterId", String.valueOf(tenant - 1))
                                .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].tenantId").value(String.valueOf(tenant)))
                .andExpect(jsonPath("$.data.items[0].balance").value("0"))
                .andExpect(jsonPath("$.data.items[0].currentLevel.name").value("起步"))
                .andExpect(jsonPath("$.data.items[0].nextLevel.remainingGrowth").value("10"))
                .andExpect(jsonPath("$.data.nextAfterId").value(String.valueOf(tenant)));
        http.perform(
                        get(path)
                                .header("Authorization", bearer)
                                .param("afterId", String.valueOf(tenant))
                                .param("size", "1"))
                .andExpect(jsonPath("$.data.items[0].tenantId").value(String.valueOf(second)))
                .andExpect(
                        jsonPath("$.data.items[0].nextLevel")
                                .value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.nextAfterId").value(org.hamcrest.Matchers.nullValue()));
        http.perform(
                        get(PUBLIC)
                                .param("tenantId", String.valueOf(tenant))
                                .header("Authorization", bearer))
                .andExpect(jsonPath("$.data.items[0].balance").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.items[0].currentLevel").doesNotHaveJsonPath());
        service.publish(actor, tenant, terms(1));
        db.update("UPDATE operator_tenant SET enabled=FALSE WHERE id=?", second);
        http.perform(
                        get(path)
                                .header("Authorization", bearer)
                                .param("afterId", String.valueOf(tenant - 1)))
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    void replacesWholeEditionsAndReplaysTheirOriginalTermsAfterWithdrawal() throws Exception {
        http.perform(get(managed).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revision").value(0))
                .andExpect(jsonPath("$.data.publishedAt").isEmpty());
        http.perform(get(PUBLIC).param("tenantId", String.valueOf(tenant)))
                .andExpect(jsonPath("$.data.items").isEmpty());
        PublishLevels original = terms(0, level(" 普通 ", 0), level("白银", 100));
        byte[] first =
                putBody(original, auth)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.levels[0].name").value("普通"))
                        .andExpect(jsonPath("$.data.levels[1].description").value("条款 100"))
                        .andExpect(jsonPath("$.data.levels[1].rank").value(2))
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray();
        original.levels.get(0).name = "普通";
        putBody(terms(0), auth)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LEVEL_REVISION_CHANGED"));
        PublishLevels reused = terms(0, level("其他", 0));
        reused.requestId = original.requestId;
        putBody(reused, auth)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LEVEL_REQUEST_REUSED"));
        putBody(terms(1, level("入门", 0)), auth).andExpect(jsonPath("$.data.revision").value(2));
        http.perform(get(PUBLIC).param("tenantId", String.valueOf(tenant)))
                .andExpect(jsonPath("$.data.items[0].levels.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].levels[0].name").value("入门"));
        putBody(terms(2), auth).andExpect(jsonPath("$.data.revision").value(3));
        http.perform(get(PUBLIC).param("tenantId", String.valueOf(tenant)))
                .andExpect(jsonPath("$.data.items").isEmpty());
        assertEquals(
                json.readTree(first),
                json.readTree(
                        putBody(original, auth).andReturn().getResponse().getContentAsByteArray()));
        assertEquals(3, service.managed(actor, tenant).revision);
        assertEquals(3, audits());
    }

    @Test
    void rejectsInvalidRowsAndOptimisticRevisionWithoutPublishingPartialData() throws Exception {
        LevelInput base = level("Basic", 0),
                high = level("高级", 100),
                fraction = level("小数", 1),
                blank = level("说明", 1);
        fraction.minGrowth = new BigDecimal("1.2");
        blank.description = " ";
        List<PublishLevels> invalid =
                Arrays.asList(
                        terms(0, (LevelInput) null),
                        terms(0, level("", 0)),
                        terms(0, level(" ", 0)),
                        terms(0, level(String.join("", Collections.nCopies(33, "甲")), 0)),
                        terms(0, high),
                        terms(0, base, level(" basic ", 1)),
                        terms(0, base, level("相同", 0)),
                        terms(0, base, high, level("倒序", 2)),
                        terms(0, base, level("低", -1)),
                        terms(0, base, level("高", 1000000001)),
                        terms(0, base, fraction),
                        terms(0, base, blank));
        for (PublishLevels request : invalid)
            putBody(request, auth).andExpect(status().isBadRequest());
        ObjectNode body = json.valueToTree(terms(0, base));
        for (String field : Arrays.asList("requestId", "expectedRevision", "levels"))
            putBody(body.deepCopy().putNull(field), auth).andExpect(status().isBadRequest());
        putBody(body.deepCopy().put("requestId", "invalid"), auth)
                .andExpect(status().isBadRequest());
        for (String value : Arrays.asList("-1", "1.3", "2147483647"))
            putBody(body.deepCopy().put("expectedRevision", new BigDecimal(value)), auth)
                    .andExpect(status().isBadRequest());
        for (String field : Arrays.asList("name", "minGrowth", "description")) {
            ObjectNode missing = body.deepCopy();
            ((ObjectNode) missing.at("/levels/0")).putNull(field);
            putBody(missing, auth).andExpect(status().isBadRequest());
        }
        high.description = String.join("", Collections.nCopies(201, "甲"));
        putBody(terms(0, base, high), auth).andExpect(status().isBadRequest());
        LevelInput[] all = new LevelInput[21];
        for (int index = 0; index < all.length; index++) all[index] = level("等级" + index, index);
        putBody(terms(0, all), auth).andExpect(status().isBadRequest());
        assertEquals(0, audits());
        all[19].minGrowth = BigDecimal.valueOf(1000000000);
        putBody(terms(0, Arrays.copyOf(all, 20)), auth)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.levels.length()").value(20));
    }

    @Test
    void separatesManagerRolesAndHidesDisabledTenants() throws Exception {
        PublishLevels request = terms(0, level("新手", 0));
        String outsider = "Bearer " + tokens.issue(other);
        http.perform(get(managed)).andExpect(status().isUnauthorized());
        http.perform(
                        put(managed)
                                .contentType("application/json")
                                .content(json.writeValueAsBytes(request)))
                .andExpect(status().isUnauthorized());
        for (boolean station : Arrays.asList(false, true)) {
            if (station) grant(other, tenant, "STATION_MANAGER");
            http.perform(get(managed).header("Authorization", outsider))
                    .andExpect(status().isNotFound());
            putBody(request, outsider).andExpect(status().isNotFound());
        }
        putBody(request, auth).andExpect(status().isOk());
        db.update("UPDATE operator_tenant SET enabled=FALSE WHERE id=?", tenant);
        http.perform(get(managed).header("Authorization", auth)).andExpect(status().isNotFound());
        putBody(request, auth).andExpect(status().isNotFound());
        http.perform(get(PUBLIC).param("tenantId", String.valueOf(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    void cursorPagesWholeOperatorsNotLevelsAndOmitsWithdrawnTenants() throws Exception {
        long withdrawn = newTenant(other), last = newTenant(other);
        PublishLevels first = terms(0, level("基础", 0), level("白银", 90));
        service.publish(actor, tenant, first);
        service.publish(other, withdrawn, first);
        service.publish(other, withdrawn, terms(1));
        service.publish(other, last, terms(0, level("乙级", 0)));
        String after = String.valueOf(tenant - 1);
        http.perform(get(PUBLIC).param("afterId", after).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].levels.length()").value(2))
                .andExpect(jsonPath("$.data.nextAfterId").value(String.valueOf(tenant)));
        http.perform(get(PUBLIC).param("afterId", String.valueOf(tenant)).param("size", "1"))
                .andExpect(jsonPath("$.data.items[0].tenantId").value(String.valueOf(last)))
                .andExpect(jsonPath("$.data.nextAfterId").isEmpty());
        http.perform(get(PUBLIC).param("afterId", after))
                .andExpect(jsonPath("$.data.items[1].levels[0].name").value("乙级"));
        for (String query : Arrays.asList("size=0", "size=21", "afterId=-1", "tenantId=0"))
            http.perform(get(PUBLIC + "?" + query)).andExpect(status().isBadRequest());
    }

    Set<String> race(List<PublishLevels> edits) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(edits.size());
        CyclicBarrier start = new CyclicBarrier(edits.size());
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (PublishLevels edit : edits)
                futures.add(
                        pool.submit(
                                () -> {
                                    start.await(10, TimeUnit.SECONDS);
                                    try {
                                        return "published:"
                                                + service.publish(actor, tenant, edit).revision;
                                    } catch (AdminProblem conflict) {
                                        return conflict.code;
                                    }
                                }));
            Set<String> outcomes = new HashSet<>();
            for (Future<String> result : futures) outcomes.add(result.get(20, TimeUnit.SECONDS));
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void serializesSameKeyAndCompetingEditorsOnTheTenant() throws Exception {
        PublishLevels first = terms(0, level("白银", 0));
        assertEquals(Collections.singleton("published:1"), race(Collections.nCopies(4, first)));
        assertEquals(1, audits());
        assertEquals(
                new HashSet<>(Arrays.asList("published:2", "LEVEL_REVISION_CHANGED")),
                race(Arrays.asList(terms(1), terms(1, level("新版", 0)))));
        assertEquals(2, audits());
    }

    @Test
    void rollsBackDefinitionsHeaderAndAuditAndEnforcesDatabaseGuards() {
        PublishLevels edit = terms(0, level("基础", 0), level("白银", 100));
        transactions.executeWithoutResult(
                transaction -> {
                    service.publish(actor, tenant, edit);
                    transaction.setRollbackOnly();
                });
        assertEquals(0, audits());
        assertEquals(0, service.managed(actor, tenant).revision);
        service.publish(actor, tenant, edit);
        String insert =
                "INSERT INTO member_level_definition(tenant_id,revision,position_no,name,min_growth,description) VALUES(?,?,?,'无效',?,'条款')";
        assertThrows(
                DataIntegrityViolationException.class, () -> db.update(insert, tenant, 1, 3, 100));
        assertThrows(
                DataIntegrityViolationException.class, () -> db.update(insert, tenant, 2, 1, 0));
        SQLException check =
                (SQLException)
                        assertThrows(
                                        DataAccessException.class,
                                        () -> db.update(insert, tenant, 1, 21, 150))
                                .getMostSpecificCause();
        assertTrue(
                "23513".equals(check.getSQLState()) || check.getErrorCode() == 3819,
                check.getMessage());
        assertEquals(2, service.catalog(tenant, 0, 1).items.get(0).levels.size());
    }
}
