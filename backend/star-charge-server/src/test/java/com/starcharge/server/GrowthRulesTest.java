package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.GrowthRules;
import com.starcharge.server.admin.GrowthRules.*;
import com.starcharge.server.security.AdminTokens;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
        properties = {
            "spring.datasource.url=${GROWTH_IT_DB_URL:jdbc:h2:mem:growthRules;MODE=MySQL;DB_CLOSE_DELAY=-1}",
            "spring.datasource.username=${GROWTH_IT_DB_USER:sa}",
            "spring.datasource.password=${GROWTH_IT_DB_PASSWORD:}",
            "billing.worker.enabled=false",
            "refund.reconciliation-cron=-",
            "payment.reconciliation-cron=-"
        })
@AutoConfigureMockMvc
class GrowthRulesTest {
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired AdminTokens tokens;
    @Autowired GrowthRules rules;
    @Autowired TransactionTemplate tx;
    long actor, other, tenant;
    String path, auth;

    @BeforeAll
    static void seed(@Autowired DataSource source) {
        new ResourceDatabasePopulator(
                        new ClassPathResource("fixtures/demo.sql"),
                        new ClassPathResource("fixtures/demo_admin.sql"))
                .execute(source);
    }

    @BeforeEach
    void fixture() {
        actor =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        other =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_b'", Long.class);
        String code = UUID.randomUUID().toString();
        db.update("INSERT INTO operator_tenant(tenant_code,name) VALUES(?,'成长值测试')", code);
        tenant =
                db.queryForObject(
                        "SELECT id FROM operator_tenant WHERE tenant_code=?", Long.class, code);
        grant(actor, "OPERATOR_ADMIN");
        path = "/api/v1/admin/operators/" + tenant + "/growth-rules";
        auth = "Bearer " + tokens.issue(actor);
    }

    void grant(long admin, String role) {
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", admin, tenant);
        db.update(
                "INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code=?",
                admin,
                tenant,
                role);
    }

    PublishGrowthRule edit(int base, int rate) {
        PublishGrowthRule request = new PublishGrowthRule();
        request.expectedVersion = BigDecimal.valueOf(base);
        request.growthPerYuan = BigDecimal.valueOf(rate);
        request.requestId = UUID.randomUUID().toString();
        return request;
    }

    ResultActions putRule(Object body, String bearer) throws Exception {
        return http.perform(
                put(path)
                        .header("Authorization", bearer)
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(body)));
    }

    int audits() {
        return db.queryForObject(
                "SELECT COUNT(*) FROM sys_operation_log WHERE tenant_id=? AND operation='GROWTH_RULE_PUBLISH'",
                Integer.class,
                tenant);
    }

    @Test
    void validatesRulesAndRestrictsOperatorAndStationScopes() throws Exception {
        PublishGrowthRule request = edit(0, 100);
        ObjectNode body = json.valueToTree(request);
        http.perform(get(path)).andExpect(status().isUnauthorized());
        http.perform(put(path).contentType("application/json").content(body.toString()))
                .andExpect(status().isUnauthorized());
        String outsider = "Bearer " + tokens.issue(other);
        for (boolean station : Arrays.asList(false, true)) {
            if (station) grant(other, "STATION_MANAGER");
            http.perform(get(path).header("Authorization", outsider))
                    .andExpect(status().isNotFound());
            putRule(body, outsider).andExpect(status().isNotFound());
        }
        http.perform(get(path).header("Authorization", auth))
                .andExpect(jsonPath("$.data.current.version").value(0))
                .andExpect(jsonPath("$.data.current.growthPerYuan").value(0));
        for (String field : Arrays.asList("expectedVersion", "growthPerYuan", "requestId"))
            putRule(body.deepCopy().putNull(field), auth).andExpect(status().isBadRequest());
        for (String bad : Arrays.asList("-1", "1.5", "101"))
            putRule(body.deepCopy().put("growthPerYuan", new BigDecimal(bad)), auth)
                    .andExpect(status().isBadRequest());
        putRule(body.deepCopy().put("requestId", "invalid"), auth)
                .andExpect(status().isBadRequest());
        putRule(body.deepCopy().put("expectedVersion", -1), auth)
                .andExpect(status().isBadRequest());
        assertEquals(0, audits());
        putRule(body, auth)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.growthPerYuan").value(100));
        db.update("UPDATE operator_tenant SET enabled=FALSE WHERE id=?", tenant);
        http.perform(get(path).header("Authorization", auth)).andExpect(status().isNotFound());
        putRule(body, auth).andExpect(status().isNotFound());
        assertEquals(0, rules.current(tenant).growthPerYuan);
    }

    @Test
    void retriesOriginalEditionAndDetectsStaleOrReusedRequests() throws Exception {
        PublishGrowthRule first = edit(0, 3);
        byte[] original = putRule(first, auth).andReturn().getResponse().getContentAsByteArray();
        putRule(edit(1, 0), auth).andExpect(jsonPath("$.data.version").value(2));
        assertEquals(
                json.readTree(original),
                json.readTree(
                        putRule(first, auth).andReturn().getResponse().getContentAsByteArray()));
        first.growthPerYuan = BigDecimal.ONE;
        putRule(first, auth)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("GROWTH_REQUEST_REUSED"));
        putRule(edit(0, 1), auth)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("GROWTH_VERSION_CHANGED"));
        assertEquals(2, audits());
    }

    @Test
    void competingPublicationsAndRollbackCannotDuplicateRuleOrAudit() throws Exception {
        PublishGrowthRule same = edit(0, 7);
        tx.executeWithoutResult(
                status -> {
                    rules.publish(actor, tenant, same);
                    status.setRollbackOnly();
                });
        assertEquals(0, audits());
        assertEquals(0, rules.current(tenant).version);
        assertEquals(Collections.singleton("1"), race(Collections.nCopies(4, same)));
        assertEquals(1, audits());
        assertEquals(
                new HashSet<>(Arrays.asList("2", "GROWTH_VERSION_CHANGED")),
                race(Arrays.asList(edit(1, 2), edit(1, 0))));
        assertEquals(2, audits());
    }

    Set<String> race(List<PublishGrowthRule> edits) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(edits.size());
        CyclicBarrier barrier = new CyclicBarrier(edits.size());
        try {
            List<Future<String>> results = new ArrayList<>();
            for (PublishGrowthRule request : edits)
                results.add(
                        pool.submit(
                                () -> {
                                    barrier.await(10, TimeUnit.SECONDS);
                                    try {
                                        return String.valueOf(
                                                rules.publish(actor, tenant, request).version);
                                    } catch (AdminProblem conflict) {
                                        return conflict.code;
                                    }
                                }));
            Set<String> out = new HashSet<>();
            for (Future<String> result : results) out.add(result.get(20, TimeUnit.SECONDS));
            return out;
        } finally {
            pool.shutdownNow();
        }
    }
}
