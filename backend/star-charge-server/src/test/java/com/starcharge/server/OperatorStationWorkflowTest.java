package com.starcharge.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.OperatorService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:onboarding;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password="})
@AutoConfigureMockMvc
class OperatorStationWorkflowTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired OperatorService operators;
    private static final String PW = "Local-Test-Only-88";
    private JsonNode call(HttpMethod method, String path, String token, ObjectNode body, int expected) throws Exception {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req = request(method, "/api/v1/" + path);
        if (body != null) req.contentType("application/json").content(body.toString());
        if (token != null) req.header("Authorization", "Bearer " + token);
        return json.readTree(http.perform(req).andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray()).get("data");
    }
    private String login(String name) throws Exception {
        return call(HttpMethod.POST, "admin/login", null, json.createObjectNode().put("username",name).put("password",PW),200).get("accessToken").asText();
    }
    private ObjectNode onboarding(String code) {
        return json.createObjectNode().put("tenantCode",code).put("name",code).put("reason","开通测试运营商")
                .put("username","op_"+code).put("password",PW);
    }
    @Test void firstAdminOnboardsAtomicallyAndCannotBeReplacedByRestart() throws Exception {
        operators.bootstrap("platform", PW);
        operators.bootstrap("another", PW);
        String platform = login("platform");
        assertTrue(call(HttpMethod.GET,"admin/me",platform,null,200).get("platformAdmin").asBoolean());
        call(HttpMethod.POST,"admin/operators",platform,onboarding("A"),200);
        String operator = login("op_A");
        assertEquals("A",call(HttpMethod.GET,"admin/me",operator,null,200).at("/managedOperators/0/tenantCode").asText());
        call(HttpMethod.POST,"admin/operators",operator,onboarding("B"),403);
        call(HttpMethod.POST,"admin/operators",platform,onboarding("B").put("username","op_A"),409);
        assertEquals(0,(int)db.queryForObject("SELECT COUNT(*) FROM operator_tenant WHERE tenant_code='B'",Integer.class));
        assertEquals(1,(int)db.queryForObject("SELECT COUNT(*) FROM sys_operation_log WHERE operation='OPERATOR_ONBOARD' AND tenant_id=(SELECT id FROM operator_tenant WHERE tenant_code='A') AND reason=? AND station_id IS NULL AND target_admin_id IS NOT NULL",Integer.class,"开通测试运营商"));
        assertEquals(0,(int)db.queryForObject("SELECT COUNT(*) FROM sys_admin WHERE username='another'",Integer.class));
    }
    @Test void stationsAndManagerGrantsStayInsideTheirTenantAndTrackPublicVisibility() throws Exception {
        operators.bootstrap("platform", PW);
        String platform = login("platform");
        String tenant = call(HttpMethod.POST,"admin/operators",platform,onboarding("ST"),200).get("id").asText();
        call(HttpMethod.POST,"admin/operators",platform,onboarding("OTHER"),200);
        String owner = login("op_ST"), other = login("op_OTHER");
        String create = "admin/operators/" + tenant + "/stations";
        ObjectNode station = json.createObjectNode().put("stationCode","S01").put("name","东站").put("city","杭州")
                .put("address","东路").put("operatingStatus","OPEN").put("openingHours","全天");
        call(HttpMethod.POST,create,other,station,404);
        call(HttpMethod.POST,create,owner,station.deepCopy().put("longitude",120),400);
        JsonNode created = call(HttpMethod.POST,create,owner,station,200);
        assertFalse(created.get("published").asBoolean());
        String path = "admin/stations/" + created.get("id").asText();
        call(HttpMethod.POST,create,owner,station,409);
        String second = "admin/stations/" + call(HttpMethod.POST,create,owner,station.deepCopy().put("stationCode","S02"),200).get("id").asText();
        call(HttpMethod.PUT,path,other,station,404);
        call(HttpMethod.POST,path+"/managers",owner,json.createObjectNode().put("username","chief").put("password",PW),200);
        String chief = login("chief");
        call(HttpMethod.GET,path,chief,null,200);
        call(HttpMethod.GET,second,chief,null,404);
        call(HttpMethod.PUT,path,chief,station,404);
        call(HttpMethod.PUT,second+"/managers/chief",other,null,404);
        call(HttpMethod.PUT,second+"/managers/chief",owner,null,200);
        call(HttpMethod.PUT,second+"/managers/chief",owner,null,200);
        assertEquals(1,call(HttpMethod.GET,second+"/managers",owner,null,200).size());
        call(HttpMethod.GET,second,chief,null,200);
        call(HttpMethod.DELETE,second+"/managers/chief",owner,null,200);
        call(HttpMethod.GET,second,chief,null,404);
        assertEquals(0,call(HttpMethod.GET,"stations",null,null,200).get("items").size());
        call(HttpMethod.PUT,path+"/publication",owner,json.createObjectNode().put("published",true),200);
        assertEquals("全天",call(HttpMethod.GET,"stations",null,null,200).at("/items/0/openingHours").asText());
        call(HttpMethod.PUT,path,owner,station.put("operatingStatus","CLOSED"),200);
        assertEquals(0,call(HttpMethod.GET,"stations",null,null,200).get("items").size());
    }
}
