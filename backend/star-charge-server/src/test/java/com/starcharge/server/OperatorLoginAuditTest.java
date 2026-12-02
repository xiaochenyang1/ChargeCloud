package com.starcharge.server;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.security.AdminTokens;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
    "spring.datasource.url=${LOGIN_AUDIT_IT_DB_URL:jdbc:h2:mem:operatorLoginAudit;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${LOGIN_AUDIT_IT_DB_USER:sa}",
    "spring.datasource.password=${LOGIN_AUDIT_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@Transactional
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperatorLoginAuditTest {
    private static final String FROM = "2024-02-29", TO = "2024-03-01";
    private static final String PASSWORD = "Local-Audit-Test-2026";
    @Autowired DataSource source;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired AdminTokens tokens;
    @Autowired ObjectMapper json;
    @Autowired BCryptPasswordEncoder passwords;
    private long tenant, otherTenant, operator, otherOperator, member, platform, shared;

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator(new ClassPathResource("fixtures/demo.sql"),
                new ClassPathResource("fixtures/demo_admin.sql"));
        fixtures.setSqlScriptEncoding("UTF-8");
        fixtures.execute(source);
        tenant = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_A'");
        otherTenant = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        operator = number("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        otherOperator = number("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        String hash = passwords.encode(PASSWORD);
        member = create("login_audit_member", hash);
        platform = create("login_audit_platform", hash);
        shared = create("login_audit_shared", hash);
        grant(member, tenant);
        grant(platform, tenant);
        grant(shared, tenant);
        grant(shared, otherTenant);
        db.update("INSERT INTO sys_platform_admin(admin_id) VALUES(?)", platform);
        db.update("INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code='STATION_MANAGER'",
                member, tenant);
    }

    @Test
    void recordsSuccessAndFailureWithStableEventTimeAccountAndTenant() throws Exception {
        Instant before = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String from = before.atOffset(ZoneOffset.ofHours(8)).toLocalDate().toString();
        login("login_audit_member", PASSWORD).andExpect(status().isOk());
        login("login_audit_member", "Wrong-Local-Test").andExpect(status().isUnauthorized());
        db.update("UPDATE sys_admin SET username='login_audit_renamed',enabled=FALSE WHERE id=?", member);
        login("login_audit_renamed", PASSWORD).andExpect(status().isUnauthorized());
        db.update("DELETE FROM sys_admin_role WHERE admin_id=? AND tenant_id=?", member, tenant);
        db.update("DELETE FROM sys_admin_tenant WHERE admin_id=? AND tenant_id=?", member, tenant);
        grant(member, otherTenant);
        db.update("UPDATE sys_admin SET enabled=TRUE WHERE id=?", member);
        login("login_audit_renamed", PASSWORD).andExpect(status().isOk());
        Instant after = Instant.now();
        String to = after.atOffset(ZoneOffset.ofHours(8)).toLocalDate().toString();
        http.perform(query(tenant, operator, from, to).param("adminId", Long.toString(member)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.items[*].username", contains("login_audit_renamed", "login_audit_member", "login_audit_member")))
                .andExpect(jsonPath("$.data.items[*].success", contains(false, false, true)))
                .andExpect(jsonPath("$.data.items[0].createdAt").value(org.hamcrest.Matchers.endsWith("+08:00")));
        byte[] response = http.perform(query(otherTenant, otherOperator, from, to).param("adminId", Long.toString(member)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[*].username", contains("login_audit_renamed")))
                .andReturn().getResponse().getContentAsByteArray();
        Instant recorded = OffsetDateTime.parse(json.readTree(response).at("/data/items/0/createdAt").asText()).toInstant();
        assertTrue(!recorded.isBefore(before) && !recorded.isAfter(after));
    }

    @Test
    void keepsUnknownSharedPlatformAndLegacyAttemptsUnavailableToOperators() throws Exception {
        LocalDate today = LocalDate.now(ZoneOffset.ofHours(8));
        event(120, null, null, "login_audit_member", true, today + "T12:00:00");
        login("login_audit_shared", PASSWORD).andExpect(status().isOk());
        login("login_audit_platform", PASSWORD).andExpect(status().isOk());
        login("login_audit_unknown", PASSWORD).andExpect(status().isUnauthorized());
        assertEquals(4, number("SELECT COUNT(*) FROM sys_login_log WHERE tenant_id IS NULL"));
        assertEquals(shared, number("SELECT admin_id FROM sys_login_log WHERE username='login_audit_shared'"));
        assertNull(db.queryForObject("SELECT admin_id FROM sys_login_log WHERE username='login_audit_unknown'", Long.class));
        for (long[] scope : new long[][] {{tenant, operator}, {otherTenant, otherOperator}}) {
            http.perform(query(scope[0], scope[1], today.toString(), today.toString()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0));
        }
    }

    @Test
    void combinesFiltersAndPagesAcrossInclusiveBeijingDates() throws Exception {
        event(101, member, tenant, "member", false, "2024-02-28T23:59:59");
        event(102, member, tenant, "member", false, FROM + "T00:00:00");
        event(103, member, tenant, "member", false, TO + "T23:59:59");
        event(104, member, tenant, "member", true, TO + "T23:59:59");
        event(105, member, tenant, "member", false, "2024-03-02T00:00:00");
        event(106, otherOperator, otherTenant, "other", false, TO + "T23:59:59");
        event(107, operator, tenant, "operator", false, TO + "T23:59:59");
        http.perform(filteredPage()).andExpect(status().isOk()).andExpect(jsonPath("$.data.items[*].id", contains("103")))
                .andExpect(jsonPath("$.data.items[0].createdAt").value(TO + "T23:59:59+08:00"))
                .andExpect(jsonPath("$.data.nextBeforeId").value("103"));
        http.perform(filteredPage().param("beforeId", "103")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains("102")))
                .andExpect(jsonPath("$.data.items[0].createdAt").value(FROM + "T00:00:00+08:00"))
                .andExpect(jsonPath("$.data.nextBeforeId").value(nullValue()));
        http.perform(query(tenant, operator, FROM, TO).param("adminId", Long.toString(otherOperator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0));
        assertEquals(7, number("SELECT COUNT(*) FROM sys_login_log"));
    }

    @Test
    void rejectsCrossTenantAndNonOperatorQueriesAndInvalidFilters() throws Exception {
        http.perform(get(path(tenant)).param("from", FROM).param("to", TO)).andExpect(status().isUnauthorized());
        for (long actor : new long[] {otherOperator, member, platform, shared}) {
            http.perform(query(tenant, actor, FROM, TO)).andExpect(status().isNotFound());
        }
        http.perform(query(tenant, operator, FROM, "2024-03-31")).andExpect(status().isBadRequest());
        http.perform(query(tenant, operator, FROM, TO).param("success", "unknown")).andExpect(status().isBadRequest());
        http.perform(query(tenant, operator, FROM, TO).param("size", "101")).andExpect(status().isBadRequest());
    }

    private long create(String username, String hash) {
        db.update("INSERT INTO sys_admin(username,password_hash) VALUES(?,?)", username, hash);
        return number("SELECT id FROM sys_admin WHERE username=?", username);
    }

    private void grant(long adminId, long tenantId) {
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", adminId, tenantId);
    }

    private ResultActions login(String username, String password) throws Exception {
        return http.perform(post("/api/v1/admin/login").contentType("application/json")
                .content(json.createObjectNode().put("username", username).put("password", password).toString()));
    }

    private void event(long id, Long adminId, Long tenantId, String username, boolean success, String time) {
        db.update("INSERT INTO sys_login_log(id,admin_id,tenant_id,username,success,create_time) VALUES(?,?,?,?,?,?)",
                id, adminId, tenantId, username, success, LocalDateTime.parse(time));
    }

    private MockHttpServletRequestBuilder filteredPage() {
        return query(tenant, operator, FROM, TO).param("adminId", Long.toString(member)).param("success", "false").param("size", "1");
    }

    private MockHttpServletRequestBuilder query(long tenantId, long actor, String from, String to) {
        return get(path(tenantId)).header("Authorization", "Bearer " + tokens.issue(actor)).param("from", from).param("to", to);
    }

    private static String path(long tenantId) { return "/api/v1/admin/operators/" + tenantId + "/login-audit"; }
    private long number(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
}
