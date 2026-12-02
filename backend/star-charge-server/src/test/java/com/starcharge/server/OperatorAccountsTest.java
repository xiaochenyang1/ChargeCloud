package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.security.AdminTokens;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = {
    "spring.datasource.url=${ACCOUNTS_IT_DB_URL:jdbc:h2:mem:operatorAccounts;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${ACCOUNTS_IT_DB_USER:sa}",
    "spring.datasource.password=${ACCOUNTS_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperatorAccountsTest {
    private static final String INITIAL = "Initial-2026-Test", RESET = "New-2026-Password";
    @Autowired DataSource source;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired AdminTokens tokens;
    @Autowired ObjectMapper json;
    private long operator, outsider, tenant, foreign, station, foreignStation;

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator(new ClassPathResource("fixtures/demo.sql"),
                new ClassPathResource("fixtures/demo_admin.sql"));
        fixtures.setSqlScriptEncoding("UTF-8");
        fixtures.execute(source);
        operator = number("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        outsider = number("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        tenant = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_A'");
        foreign = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        station = number("SELECT MIN(id) FROM charge_station WHERE tenant_id=?", tenant);
        foreignStation = number("SELECT MIN(id) FROM charge_station WHERE tenant_id=?", foreign);
    }

    @Test
    void createsStationManagerAndPaginatesWithoutLeakingCredentials() throws Exception {
        http.perform(get(base())).andExpect(status().isUnauthorized());
        http.perform(get(base()).header("Authorization", auth(outsider))).andExpect(status().isNotFound());
        create("unassigned_v42", foreignStation).andExpect(status().isNotFound());
        assertEquals(0, number("SELECT COUNT(*) FROM sys_admin WHERE username='unassigned_v42'"));
        long id = createLocal("list_manager_v42");
        create("list_manager_v42", station).andExpect(status().isConflict());
        assertEquals(1, number("SELECT COUNT(*) FROM sys_admin_station WHERE admin_id=? AND tenant_id=? AND station_id=?", id, tenant, station));
        http.perform(get(base()).header("Authorization", auth(id))).andExpect(status().isNotFound());
        JsonNode first = data(http.perform(get(base()).header("Authorization", auth(operator)).param("size", "1")).andExpect(status().isOk()));
        assertEquals(1, first.path("items").size());
        String cursor = first.path("nextBeforeId").asText();
        assertEquals(first.at("/items/0/id").asText(), cursor);
        assertFalse(first.at("/items/0").has("passwordHash"));
        JsonNode rest = data(http.perform(get(base()).header("Authorization", auth(operator)).param("beforeId", cursor)).andExpect(status().isOk()));
        assertTrue(rest.path("nextBeforeId").isNull());
        assertTrue(rest.path("items").findValuesAsText("username").contains("demo_admin_a"));
        assertFalse(rest.path("items").findValuesAsText("username").contains("demo_admin_b"));
        assertEquals(1, audit(id, "STATION_ACCOUNT_CREATE"));
    }

    @Test
    void managesCredentialsAndDoesNotReviveOldTokens() throws Exception {
        long id = createLocal("lifecycle_manager_v42");
        String legacy = auth(id);
        String original = login("lifecycle_manager_v42", INITIAL);
        detail(legacy).andExpect(status().isOk());
        detail(original).andExpect(status().isOk());
        change(id, "", reason().put("username", "demo_admin_a")).andExpect(status().isConflict());
        change(id, "", reason().put("username", "renamed_manager_v42")).andExpect(status().isOk());
        credentials("lifecycle_manager_v42", INITIAL).andExpect(status().isUnauthorized());
        detail(login("renamed_manager_v42", INITIAL)).andExpect(status().isOk());
        change(id, "/status", reason().put("enabled", false)).andExpect(status().isOk()).andExpect(jsonPath("$.data.enabled").value(false));
        change(id, "/status", reason().put("enabled", false)).andExpect(status().isOk());
        detail(original).andExpect(status().isUnauthorized());
        credentials("renamed_manager_v42", INITIAL).andExpect(status().isUnauthorized());
        change(id, "/status", reason().put("enabled", true)).andExpect(status().isOk());
        detail(legacy).andExpect(status().isUnauthorized());
        detail(original).andExpect(status().isUnauthorized());
        String current = login("renamed_manager_v42", INITIAL);
        detail(current).andExpect(status().isOk());
        change(id, "/password", reason().put("password", "汉字汉字汉字汉字汉字汉字汉字汉字汉字汉字汉字汉字汉字")).andExpect(status().isBadRequest());
        db.update("UPDATE sys_admin SET failed_attempts=5,locked_until=? WHERE id=?", java.sql.Timestamp.valueOf("2099-12-01 00:00:00"), id);
        change(id, "/password", reason().put("password", RESET)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.password").doesNotExist());
        assertEquals(0, number("SELECT failed_attempts FROM sys_admin WHERE id=?", id));
        assertNull(db.queryForObject("SELECT locked_until FROM sys_admin WHERE id=?", java.sql.Timestamp.class, id));
        detail(current).andExpect(status().isUnauthorized());
        credentials("renamed_manager_v42", INITIAL).andExpect(status().isUnauthorized());
        detail(login("renamed_manager_v42", RESET)).andExpect(status().isOk());
        assertEquals(2, number("SELECT auth_version FROM sys_admin WHERE id=?", id));
        for (String action : new String[] {"RENAME", "DISABLE", "ENABLE", "PASSWORD_RESET"}) assertEquals(1, audit(id, "STATION_ACCOUNT_" + action));
        assertEquals(0, number("SELECT COUNT(*) FROM sys_operation_log WHERE target_admin_id=? AND reason LIKE ?", id, "%" + RESET + "%"));
    }

    @Test
    void leavesOtherTenantsSharedAccountsAndHigherPrivilegeAccountsReadOnly() throws Exception {
        long shared = createLocal("shared_manager_v42");
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", shared, foreign);
        long platform = createLocal("platform_manager_v42");
        db.update("INSERT INTO sys_platform_admin(admin_id) VALUES(?)", platform);
        long other = createLocal("guarded_manager_v42");
        http.perform(put(path(foreign) + "/" + other + "/status").header("Authorization", auth(outsider))
                .contentType("application/json").content(reason().put("enabled", false).toString())).andExpect(status().isNotFound());
        for (long id : new long[] {operator, outsider, shared, platform}) {
            change(id, "", reason().put("username", "should_not_write")).andExpect(status().isNotFound());
            change(id, "/status", reason().put("enabled", false)).andExpect(status().isNotFound());
            change(id, "/password", reason().put("password", RESET)).andExpect(status().isNotFound());
            assertEquals(0, audit(id, "STATION_ACCOUNT_DISABLE"));
        }
        http.perform(get(base()).header("Authorization", auth(operator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[?(@.username == 'shared_manager_v42')].manageable").value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath("$.data.items[?(@.username == 'platform_manager_v42')].manageable").value(org.hamcrest.Matchers.contains(false)));
    }

    private ResultActions create(String username, long stationId) throws Exception {
        return http.perform(post(base()).header("Authorization", auth(operator)).contentType("application/json")
                .content(reason().put("username", username).put("password", INITIAL).put("stationId", stationId).toString()));
    }

    private long createLocal(String username) throws Exception {
        JsonNode account = data(create(username, station).andExpect(status().isOk()).andExpect(jsonPath("$.data.role").value("STATION_MANAGER")));
        return Long.parseLong(account.path("id").asText());
    }

    private ResultActions change(long id, String suffix, ObjectNode body) throws Exception {
        return http.perform(put(base() + "/" + id + suffix).header("Authorization", auth(operator))
                .contentType("application/json").content(body.toString()));
    }

    private String login(String name, String password) throws Exception {
        return "Bearer " + data(credentials(name, password).andExpect(status().isOk())).path("accessToken").asText();
    }

    private ResultActions credentials(String name, String password) throws Exception {
        return http.perform(post("/api/v1/admin/login").contentType("application/json")
                .content(json.createObjectNode().put("username", name).put("password", password).toString()));
    }

    private ResultActions detail(String auth) throws Exception {
        return http.perform(get("/api/v1/admin/stations/" + station).header("Authorization", auth));
    }

    private long audit(long id, String operation) {
        return number("SELECT COUNT(*) FROM sys_operation_log WHERE admin_id=? AND tenant_id=? AND target_admin_id=? AND operation=?",
                operator, tenant, id, operation);
    }

    private ObjectNode reason() { return json.createObjectNode().put("reason", "本机权限测试"); }
    private JsonNode data(ResultActions result) throws Exception { return json.readTree(result.andReturn().getResponse().getContentAsByteArray()).path("data"); }
    private String auth(long id) { return "Bearer " + tokens.issue(id); }
    private String base() { return path(tenant); }
    private static String path(long tenantId) { return "/api/v1/admin/operators/" + tenantId + "/admin-accounts"; }
    private long number(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
}
