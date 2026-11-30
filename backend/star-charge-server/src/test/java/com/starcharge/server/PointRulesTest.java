package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.PointRules;
import com.starcharge.server.admin.PointRules.*;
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
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
        properties = {
            "spring.datasource.url=${POINTS_IT_DB_URL:jdbc:h2:mem:pointRules;MODE=MySQL;DB_CLOSE_DELAY=-1}",
            "spring.datasource.username=${POINTS_IT_DB_USER:sa}",
            "spring.datasource.password=${POINTS_IT_DB_PASSWORD:}",
            "billing.worker.enabled=false",
            "refund.reconciliation-cron=-",
            "payment.reconciliation-cron=-"
        })
@AutoConfigureMockMvc
class PointRulesTest {
    @Autowired PointRules rules;
    @Autowired JdbcTemplate db;
    @Autowired AdminTokens tokens;
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    long tenant, actor, other;

    @BeforeAll
    static void seed(@Autowired DataSource source) {
        new ResourceDatabasePopulator(
                        new ClassPathResource("fixtures/demo.sql"),
                        new ClassPathResource("fixtures/demo_admin.sql"))
                .execute(source);
    }

    @BeforeEach
    void scope() {
        String code = UUID.randomUUID().toString();
        db.update("INSERT INTO operator_tenant(tenant_code,name) VALUES(?,'积分测试')", code);
        tenant =
                db.queryForObject(
                        "SELECT id FROM operator_tenant WHERE tenant_code=?", Long.class, code);
        actor =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        other =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_b'", Long.class);
        grant(actor, "OPERATOR_ADMIN");
    }

    void grant(long admin, String role) {
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", admin, tenant);
        db.update(
                "INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code=?",
                admin,
                tenant,
                role);
    }

    public static PublishPointRule terms(int expected, int rate, Long start) {
        PublishPointRule request = new PublishPointRule();
        request.requestId = UUID.randomUUID().toString();
        request.expectedVersion = BigDecimal.valueOf(expected);
        request.pointsPerYuan = BigDecimal.valueOf(rate);
        request.effectiveAt = start == null ? null : BigDecimal.valueOf(start);
        return request;
    }

    @Test
    void selectsByInclusiveEffectiveTimeNotPublishOrderAndPagesHistory() {
        assertEquals(1, rules.list(actor, tenant, null, 1).current.pointsPerYuan);
        long start = System.currentTimeMillis() + 60_000;
        PublishPointRule future = terms(0, 100, start);
        PointRuleVersion first = rules.publish(actor, tenant, future);
        PointRuleVersion immediate = rules.publish(actor, tenant, terms(1, 0, null));
        assertNull(rules.effective(tenant, immediate.effectiveAt - 1).id);
        assertEquals(2, rules.effective(tenant, immediate.effectiveAt).version);
        assertEquals(0, rules.effective(tenant, start - 1).pointsPerYuan);
        assertEquals(first.id, rules.effective(tenant, start).id);
        assertEquals(100, rules.effective(tenant, start + 1).pointsPerYuan);
        assertEquals(0, rules.effective(tenant + 100000, start).version);
        PointRulePage page = rules.list(actor, tenant, null, 1);
        assertEquals(2, page.latestVersion);
        assertEquals(page.current.version, page.items.get(0).version);
        PointRulePage next = rules.list(actor, tenant, page.nextBeforeVersion, 1);
        assertNull(next.nextBeforeVersion);
        assertEquals(first.id, next.items.get(0).id);
        assertEquals(
                "POINT_RULE_TIME_TAKEN",
                assertThrows(
                                AdminProblem.class,
                                () -> rules.publish(actor, tenant, terms(2, 2, start)))
                        .code);
        assertEquals(
                "POINT_RULE_TIME",
                assertThrows(
                                AdminProblem.class,
                                () -> rules.publish(actor, tenant, terms(2, 2, 1L)))
                        .code);
        future.requestId = future.requestId.toUpperCase(Locale.ROOT);
        assertEquals(first.id, rules.publish(actor, tenant, future).id);
        future.effectiveAt = null;
        assertEquals(
                "POINT_RULE_REQUEST_REUSED",
                assertThrows(AdminProblem.class, () -> rules.publish(actor, tenant, future)).code);
    }

    @Test
    void serializesPublicationAndAuditsOnlySuccessfulNewVersions() throws Exception {
        PublishPointRule same = terms(0, 2, null);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            Set<Long> ids = new HashSet<>();
            for (Future<Long> result :
                    pool.invokeAll(
                            Collections.nCopies(
                                    6,
                                    (Callable<Long>) () -> rules.publish(actor, tenant, same).id)))
                ids.add(result.get());
            assertEquals(1, ids.size());
            List<Callable<String>> contenders = new ArrayList<>();
            for (int rate : Arrays.asList(5, 6))
                contenders.add(
                        () -> {
                            try {
                                rules.publish(actor, tenant, terms(1, rate, null));
                                return "published";
                            } catch (AdminProblem conflict) {
                                return conflict.code;
                            }
                        });
            Set<String> outcomes = new HashSet<>();
            for (Future<String> result : pool.invokeAll(contenders)) outcomes.add(result.get());
            assertEquals(new HashSet<>(Arrays.asList("published", "POINT_RULE_CHANGED")), outcomes);
            assertEquals(
                    2,
                    db.queryForObject(
                                    "SELECT COUNT(*) FROM sys_operation_log WHERE tenant_id=? AND admin_id=? AND operation='POINT_RULE_PUBLISH'",
                                    Integer.class,
                                    tenant,
                                    actor)
                            .intValue());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void restrictsBothRoutesToTheEnabledOperatorsOwnAdministrators() throws Exception {
        String path = "/api/v1/admin/operators/" + tenant + "/point-rules";
        String body = json.writeValueAsString(terms(0, 5, null));
        http.perform(get(path)).andExpect(status().isUnauthorized());
        http.perform(post(path).contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        String unauthorized = "Bearer " + tokens.issue(other);
        for (boolean stationManager : Arrays.asList(false, true)) {
            if (stationManager) grant(other, "STATION_MANAGER");
            http.perform(get(path).header("Authorization", unauthorized))
                    .andExpect(status().isNotFound());
            http.perform(
                            post(path)
                                    .header("Authorization", unauthorized)
                                    .contentType("application/json")
                                    .content(body))
                    .andExpect(status().isNotFound());
        }
        db.update("UPDATE operator_tenant SET enabled=FALSE WHERE id=?", tenant);
        assertThrows(AdminProblem.class, () -> rules.list(actor, tenant, null, 5));
        assertThrows(AdminProblem.class, () -> rules.publish(actor, tenant, terms(0, 6, null)));
    }

    @Test
    void validatesNumericTermsAndReturnsStablePublicVersions() throws Exception {
        String path = "/api/v1/admin/operators/" + tenant + "/point-rules",
                auth = "Bearer " + tokens.issue(actor);
        ObjectNode body = json.valueToTree(terms(0, 2, null));
        for (String invalid : Arrays.asList("-1", "2.9", "101")) {
            body.put("pointsPerYuan", new BigDecimal(invalid));
            http.perform(
                            post(path)
                                    .header("Authorization", auth)
                                    .contentType("application/json")
                                    .content(body.toString()))
                    .andExpect(status().isBadRequest());
        }
        body.put("pointsPerYuan", 100);
        http.perform(
                        post(path)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(body.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.id").doesNotExist());
        http.perform(get(path).header("Authorization", auth))
                .andExpect(jsonPath("$.data.current.pointsPerYuan").value(100));
        http.perform(get(path + "?beforeVersion=0").header("Authorization", auth))
                .andExpect(status().isBadRequest());
        body.put("requestId", UUID.randomUUID().toString());
        http.perform(
                        post(path)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(body.toString()))
                .andExpect(status().isConflict());
    }
}
