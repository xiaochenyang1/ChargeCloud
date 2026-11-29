package com.starcharge.server.owner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.security.AdminTokens;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:ownerauth;MODE=MySQL;DB_CLOSE_DELAY=-1", "spring.datasource.username=sa", "spring.datasource.password="})
@AutoConfigureMockMvc
class OwnerAccountsTest {
    @Autowired MockMvc http;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired AdminTokens admin;
    @MockBean OwnerSms sms;
    private final AtomicReference<String> sent = new AtomicReference<>();
    private final String phone="13900000001", base="/api/v1/owners";
    @BeforeEach void setup() {
        db.update("DELETE FROM charge_owner"); db.update("DELETE FROM owner_sms_challenge"); db.update("DELETE FROM owner_sms_quota");
        doAnswer(call->{sent.set(call.getArgument(2)); return null;}).when(sms).deliver(anyString(),any(),anyString());
    }
    private ObjectNode body() { return json.createObjectNode().put("phone",phone); }
    private String send(String path,ObjectNode input,int expected) throws Exception {
        return http.perform(post(base+path).contentType("application/json").content(input.toString())).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
    }
    @Test void verifiesRegistrationBothLoginsAndTokenBoundaries() throws Exception {
        ObjectNode register=body().put("purpose","REGISTER");
        send("/codes", register,200); send("/codes",register,429);
        String code=sent.get(); send("/login/code",body().put("code",code),401);
        String session=send("/registration",body().put("code",code).put("password","Local-pass123"),200);
        String token=json.readTree(session).at("/data/accessToken").asText();
        http.perform(get(base+"/me").header("Authorization","Bearer "+token)).andExpect(status().isOk()).andExpect(jsonPath("$.data.maskedPhone").value("139****0001"));
        http.perform(get("/api/v1/admin/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
        long owner=db.queryForObject("SELECT id FROM charge_owner WHERE phone=?",Long.class,phone);
        http.perform(get(base+"/me").header("Authorization","Bearer "+admin.issue(owner))).andExpect(status().isUnauthorized());
        send("/registration",body().put("code",code).put("password","Local-pass123"),401);
        send("/login/password",body().put("password","Local-pass123"),200);
        for(int i=0;i<5;i++) send("/login/password",body().put("password","incorrect"),401);
        send("/login/password",body().put("password","Local-pass123"),401);
        send("/codes",body().put("purpose","LOGIN"),200); ObjectNode login=body().put("code",sent.get());
        send("/login/code",login,200); send("/login/code",login,401);
        db.update("UPDATE charge_owner SET enabled=FALSE WHERE id=?",owner);
        http.perform(get(base+"/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
    }
    @Test void limitsWrongAndExpiredCodesAndRollsBackFailedDelivery() throws Exception {
        ObjectNode request=body().put("purpose","REGISTER");
        doThrow(OwnerSms.unavailable()).doAnswer(c->{sent.set(c.getArgument(2));return null;}).when(sms).deliver(anyString(),any(),anyString());
        send("/codes",request,503); assertEquals(0,(int)db.queryForObject("SELECT COUNT(*) FROM owner_sms_quota",Integer.class));
        send("/codes",request,200);
        String wrong="000000".equals(sent.get())?"000001":"000000";
        for(int i=0;i<5;i++) send("/registration",body().put("password","Local-pass123").put("code",wrong),401);
        send("/registration",body().put("password","Local-pass123").put("code",sent.get()),401);
        db.update("UPDATE owner_sms_challenge SET sent_at=0,attempts=0");
        send("/registration",body().put("password","Local-pass123").put("code",sent.get()),401);
    }
}
