package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.owner.OwnerMessages;
import com.starcharge.server.owner.OwnerMessages.MessageKind;
import com.starcharge.server.security.AdminTokens;
import com.starcharge.server.security.OwnerTokens;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
    "spring.datasource.url=${MESSAGES_IT_DB_URL:jdbc:h2:mem:ownerMessages;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${MESSAGES_IT_DB_USER:sa}",
    "spring.datasource.password=${MESSAGES_IT_DB_PASSWORD:}",
    "billing.worker.enabled=false", "refund.reconciliation-cron=-", "payment.reconciliation-cron=-"
})
@AutoConfigureMockMvc
@Transactional
class OwnerMessagesTest {
    private static final String PATH = "/api/v1/owners/messages";
    private static final String ORDER = "11111111-0000-0000-0000-000000000001";
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired OwnerTokens owners;
    @Autowired AdminTokens admins;
    @Autowired OwnerMessages messages;
    long owner, other, payment;

    @BeforeAll
    static void seed(@Autowired DataSource source) {
        ResourceDatabasePopulator seed = new ResourceDatabasePopulator();
        for (String script : Arrays.asList("fixtures/demo.sql", "fixtures/demo_equipment.sql", "fixtures/demo_admin.sql",
                "finance_fixture.sql", "wallet_fixture.sql")) seed.addScript(new ClassPathResource(script));
        seed.execute(source);
    }

    @BeforeEach
    void loadIds() {
        owner = id("SELECT id FROM charge_owner WHERE phone='13900006543'");
        other = id("SELECT id FROM charge_owner WHERE phone='13900006544'");
        payment = id("SELECT id FROM payment_order WHERE payment_no='11111111111111111111111111111111'");
    }

    private long id(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray()).path("data");
    }

    private ResultActions list(long author, String query) throws Exception {
        return http.perform(get(PATH + query).header("Authorization", "Bearer " + owners.issue(author)));
    }

    private ResultActions read(long author, String message) throws Exception {
        return http.perform(put(PATH + "/" + message + "/read").header("Authorization", "Bearer " + owners.issue(author)));
    }

    @Test
    void onlyConfirmedFactsAreListedAndSameTimestampPagesDoNotSkipOrDuplicate() throws Exception {
        db.update("UPDATE charge_order SET started_ms=100,ended_ms=200 WHERE order_no=?", ORDER);
        db.update("UPDATE charge_order SET ended_ms=300 WHERE order_no='bbbbbbbb-0000-0000-0000-000000000001'");
        db.update("UPDATE refund_record SET recorded_ms=1794326590000");
        List<String> keys = new ArrayList<>(), kinds = new ArrayList<>();
        String suffix = "?size=1";
        for (int itemIndex = 0; itemIndex < 5; itemIndex++) {
            JsonNode page = data(list(owner, suffix));
            assertEquals(5, page.path("unreadCount").asInt());
            assertEquals(1, page.path("items").size());
            JsonNode item = page.at("/items/0");
            String kind = item.path("kind").asText();
            kinds.add(kind);
            keys.add(kind + ":" + item.path("sourceId").asText());
            assertEquals(ORDER, item.path("orderNo").asText());
            assertTrue(item.path("sourceId").isTextual());
            assertTrue(item.path("readAt").isNull());
            assertFalse(item.toString().contains("2026111001"));
            JsonNode next = page.path("nextCursor");
            assertEquals(itemIndex == 4, next.isNull());
            suffix = "?size=1&cursor=" + next.asText();
        }
        assertEquals(Arrays.asList("REFUND", "REFUND", "PAYMENT", "CHARGING_ENDED", "CHARGING_STARTED"), kinds);
        assertEquals(5, new HashSet<>(keys).size());
        assertTrue(data(list(other, "")).path("items").isEmpty());
        assertEquals(0, id("SELECT COUNT(*) FROM owner_message_read"));
    }

    @Test
    void onlyOwnerCanMarkReadAndReplayPreservesReceipt() throws Exception {
        String message = "PAYMENT/" + payment;
        http.perform(get(PATH)).andExpect(status().isUnauthorized());
        http.perform(put(PATH + "/" + message + "/read")).andExpect(status().isUnauthorized());
        String admin = "Bearer " + admins.issue(id("SELECT id FROM sys_admin WHERE username='demo_admin_a'"));
        http.perform(get(PATH).header("Authorization", admin)).andExpect(status().isUnauthorized());
        http.perform(put(PATH + "/" + message + "/read").header("Authorization", admin)).andExpect(status().isUnauthorized());
        read(other, message).andExpect(status().isNotFound());
        read(owner, "CHARGING_STARTED/" + id("SELECT id FROM charge_order WHERE order_no=?", ORDER)).andExpect(status().isNotFound());
        read(owner, "PAYMENT/0").andExpect(status().isBadRequest());
        read(owner, "UNKNOWN/1").andExpect(status().isBadRequest());
        for (String invalid : Arrays.asList("size=0", "size=101", "cursor=", "cursor=1:UNKNOWN:1", "cursor=1:REFUND:0"))
            list(owner, "?" + invalid).andExpect(status().isBadRequest());
        JsonNode first = data(read(owner, message));
        assertTrue(first.path("readAt").asLong() > 0);
        assertEquals(first, data(read(owner, message)));
        JsonNode page = data(list(owner, ""));
        assertEquals(2, page.path("unreadCount").asInt());
        assertEquals(first.path("readAt"), page.at("/items/0/readAt"));
        assertEquals("5.46", page.at("/items/0/amount").asText());
        assertEquals(1, id("SELECT COUNT(*) FROM owner_message_read WHERE owner_id=?", owner));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentReadAttemptsPersistExactlyOneReceipt() throws Exception {
        long refund = id("SELECT id FROM refund_order WHERE refund_no='22222222222222222222222222222222'");
        String key = " WHERE owner_id=? AND event_kind='REFUND' AND source_id=?";
        ExecutorService workers = Executors.newFixedThreadPool(6);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Long>> calls = new ArrayList<>();
            for (int attempt = 0; attempt < 6; attempt++) calls.add(workers.submit(() -> {
                start.await();
                return messages.markRead(owner, MessageKind.REFUND, refund).readAt;
            }));
            start.countDown();
            long readAt = calls.get(0).get(10, TimeUnit.SECONDS);
            for (Future<Long> call : calls) assertEquals(readAt, call.get(10, TimeUnit.SECONDS).longValue());
            assertEquals(1, id("SELECT COUNT(*) FROM owner_message_read" + key, owner, refund));
        } finally {
            workers.shutdownNow();
            db.update("DELETE FROM owner_message_read" + key, owner, refund);
        }
    }
}
