package com.starcharge.server.payment;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.alipay.api.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.AdminProblem;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:payments;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "billing.worker.enabled=false",
            "payment.reconciliation-cron=-",
            "ALIPAY_APP_ID=2026000000000000",
            "ALIPAY_SELLER_ID=2088000000000000",
            "ALIPAY_NOTIFY_URL=https://api.example.test/api/v1/payments/alipay/notify",
            "ALIPAY_H5_URL=https://h5.example.test/"
        })
@AutoConfigureMockMvc
@Sql({"classpath:fixtures/demo.sql", "classpath:fixtures/demo_equipment.sql"})
class ChargingPaymentsTest {
    private static final KeyPair MERCHANT = keys(), CHANNEL = keys();
    private static final AtomicInteger OWNERS = new AtomicInteger();
    @Autowired MockMvc http;
    @Autowired ChargingPayments payments;
    @Autowired PaymentLedger ledger;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired AlipaySandbox channel;
    HttpServer server;
    AlipayClient original;
    long owner;
    String order, tradeNo;

    private static KeyPair keys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    static String encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry props) {
        props.add("ALIPAY_PRIVATE_KEY", () -> encode(MERCHANT.getPrivate().getEncoded()));
        props.add("ALIPAY_PUBLIC_KEY", () -> encode(CHANNEL.getPublic().getEncoded()));
    }

    @BeforeEach
    void bill() {
        String phone = String.format("139%08d", OWNERS.incrementAndGet());
        db.update("INSERT INTO charge_owner(phone,password_hash) VALUES(?,'fixture')", phone);
        owner = db.queryForObject("SELECT id FROM charge_owner WHERE phone=?", Long.class, phone);
        order = UUID.randomUUID().toString();
        tradeNo = "20261129" + owner;
        db.update(
                "INSERT INTO"
                    + " charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms)"
                    + " SELECT"
                    + " ?,?,?,d.station_id,d.tenant_id,d.id,g.id,'验收站',d.device_code,g.gun_no,g.qr_token,1,'FLAT',1,0,'PENDING_PAYMENT',1"
                    + " FROM charge_gun g JOIN charge_device d ON d.id=g.device_id WHERE"
                    + " d.device_code='DEMO_A-PILE-01'",
                order,
                owner,
                UUID.randomUUID().toString());
        db.update(
                "INSERT INTO"
                    + " charge_bill(order_no,bill_no,created_ms,energy_kwh,electricity_fee,service_fee,parking_fee,discount_amount,payable)"
                    + " VALUES(?,?,1,6.515,4.51,1.95,0,1,5.46)",
                order,
                UUID.randomUUID().toString());
    }

    static String sign(String value, KeyPair keys) {
        try {
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initSign(keys.getPrivate());
            sig.update(value.getBytes(StandardCharsets.UTF_8));
            return encode(sig.sign());
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    private AlipaySandbox.Trade notification(String payment, String amount) {
        return channel.notification(signedFields(payment, amount));
    }

    private Map<String, String> signedFields(String payment, String amount) {
        Map<String, String> f = new TreeMap<>();
        f.put("app_id", channel.appId);
        f.put("seller_id", channel.sellerId);
        f.put("out_trade_no", payment);
        f.put("trade_no", tradeNo);
        f.put("trade_status", "TRADE_SUCCESS");
        f.put("total_amount", amount);
        StringJoiner content = new StringJoiner("&");
        f.forEach((k, v) -> content.add(k + "=" + v));
        f.put("sign_type", "RSA2");
        f.put("sign", sign(content.toString(), CHANNEL));
        return f;
    }

    @Test
    void callbackRequiresOneVerifiedValuePerField() throws Exception {
        String number = payments.checkout(owner, order).paymentNo;
        Map<String, String> fields = signedFields(number, "5.46");
        StringJoiner encoded = new StringJoiner("&");
        for (Map.Entry<String, String> f : fields.entrySet())
            encoded.add(f.getKey() + "=" + URLEncoder.encode(f.getValue(), "UTF-8"));
        String body = encoded.toString();
        for (String invalid :
                Arrays.asList(
                        body + "&total_amount=5.46",
                        body.replace("total_amount=5.46", "total_amount=0.01"),
                        body.replace("sign_type=RSA2", "sign_type=RSA")))
            http.perform(
                            post("/api/v1/payments/alipay/notify")
                                    .contentType("application/x-www-form-urlencoded")
                                    .content(invalid))
                    .andExpect(status().isOk())
                    .andExpect(content().string("failure"));
        assertEquals(0, records());
        http.perform(
                        post("/api/v1/payments/alipay/notify")
                                .contentType("application/x-www-form-urlencoded")
                                .content(body))
                .andExpect(status().isOk())
                .andExpect(content().string("success"));
        assertEquals(1, records());
    }

    private ObjectNode success(String payment, String state) {
        return json.createObjectNode()
                .put("code", "10000")
                .put("msg", "Success")
                .put("out_trade_no", payment)
                .put("trade_no", tradeNo)
                .put("total_amount", "5.46")
                .put("trade_status", state);
    }

    // 仅测试客户端接入回环 HTTP 服务，实际使用 SDK 的序列化、HTTP 和响应验签。
    private void channelReplies(Function<String, ObjectNode> reply, KeyPair signer)
            throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    try {
                        String query =
                                URLDecoder.decode(exchange.getRequestURI().getRawQuery(), "UTF-8");
                        String method =
                                query.contains("method=alipay.trade.close")
                                        ? "alipay_trade_close_response"
                                        : "alipay_trade_query_response";
                        String body = reply.apply(method).toString();
                        byte[] wire =
                                ("{\""
                                                + method
                                                + "\":"
                                                + body
                                                + ",\"sign\":\""
                                                + sign(body, signer)
                                                + "\"}")
                                        .getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders()
                                .set("Content-Type", "application/json;charset=UTF-8");
                        exchange.sendResponseHeaders(200, wire.length);
                        exchange.getResponseBody().write(wire);
                    } finally {
                        exchange.close();
                    }
                });
        server.start();
        original = (AlipayClient) ReflectionTestUtils.getField(channel, "client");
        ReflectionTestUtils.setField(
                channel,
                "client",
                new DefaultAlipayClient(
                        "http://127.0.0.1:" + server.getAddress().getPort() + "/",
                        channel.appId,
                        encode(MERCHANT.getPrivate().getEncoded()),
                        "json",
                        "UTF-8",
                        encode(CHANNEL.getPublic().getEncoded()),
                        "RSA2"));
    }

    @AfterEach
    void stop() {
        if (server != null) {
            ReflectionTestUtils.setField(channel, "client", original);
            server.stop(0);
        }
        db.update("DELETE FROM payment_record WHERE order_no=?", order);
        db.update("DELETE FROM payment_order WHERE order_no=?", order);
    }

    private int records() {
        return db.queryForObject(
                "SELECT COUNT(*) FROM payment_record WHERE order_no=?", Integer.class, order);
    }

    private void expire(String payment) {
        db.update(
                "UPDATE payment_order SET expires_ms=1,next_check_ms=1 WHERE payment_no=?",
                payment);
    }

    @Test
    void simultaneousStartsAndVerifiedCallbacksPostOnlyOnce() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<String>> calls =
                    Collections.nCopies(8, () -> payments.checkout(owner, order).paymentNo);
            Set<String> numbers = new HashSet<>();
            for (Future<String> f : pool.invokeAll(calls)) numbers.add(f.get());
            assertEquals(1, numbers.size());
            String number = numbers.iterator().next();
            AlipaySandbox.Trade result = notification(number, "5.46");
            for (Future<PaymentLedger.Attempt> f :
                    pool.invokeAll(
                            Collections.nCopies(
                                    8,
                                    (Callable<PaymentLedger.Attempt>) () -> ledger.apply(result))))
                assertEquals("PAID", f.get().state);
            assertEquals(1, records());
            assertNull(payments.checkout(owner, order).checkoutUrl);
            assertEquals(
                    "PAID",
                    ledger.apply(new AlipaySandbox.Trade(number, tradeNo, "TRADE_CLOSED", "5.46"))
                            .state);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void validatedAmountAndOwnershipAreMandatory() {
        String number = payments.checkout(owner, order).paymentNo;
        assertThrows(AdminProblem.class, () -> payments.query(owner + 1000, order));
        assertThrows(AdminProblem.class, () -> ledger.apply(notification(number, "5.45")));
        assertThrows(
                AdminProblem.class,
                () -> ledger.apply(notification(UUID.randomUUID().toString(), "5.46")));
        assertEquals(0, records());
        assertEquals("PENDING", ledger.byNumber(number).state);
    }

    @Test
    void signedQueryAndLateNotificationShareOneRecord() throws Exception {
        String number = payments.checkout(owner, order).paymentNo;
        channelReplies(method -> success(number, "TRADE_SUCCESS"), CHANNEL);
        assertEquals("PAID", payments.query(owner, order).state);
        assertEquals("PAID", ledger.apply(notification(number, "5.46")).state);
        assertEquals(1, records());
    }

    @Test
    void invalidQuerySignatureKeepsOriginalPayment() throws Exception {
        String number = payments.checkout(owner, order).paymentNo;
        expire(number);
        channelReplies(method -> success(number, "TRADE_SUCCESS"), MERCHANT);
        assertThrows(AdminProblem.class, () -> payments.checkout(owner, order));
        assertEquals("PENDING", ledger.byNumber(number).state);
        assertEquals(0, records());
    }

    @Test
    void expiredTradeClosesOnlyAfterSignedQueryAndClose() throws Exception {
        String number = payments.checkout(owner, order).paymentNo;
        expire(number);
        List<String> calls = new CopyOnWriteArrayList<>();
        channelReplies(
                method -> {
                    calls.add(method);
                    return success(number, "WAIT_BUYER_PAY");
                },
                CHANNEL);
        payments.reconcileExpired();
        assertEquals(
                Arrays.asList("alipay_trade_query_response", "alipay_trade_close_response"), calls);
        assertEquals("CLOSED", ledger.byNumber(number).state);
        assertNotEquals(number, payments.checkout(owner, order).paymentNo);
        assertEquals(0, records());
    }

    @Test
    void uncertainCloseKeepsOriginalPaymentPending() throws Exception {
        String number = payments.checkout(owner, order).paymentNo;
        expire(number);
        channelReplies(
                method ->
                        method.equals("alipay_trade_close_response")
                                ? json.createObjectNode()
                                        .put("code", "40004")
                                        .put("sub_code", "ACQ.SYSTEM_ERROR")
                                : success(number, "WAIT_BUYER_PAY"),
                CHANNEL);
        assertThrows(AdminProblem.class, () -> payments.checkout(owner, order));
        assertEquals("PENDING", ledger.byNumber(number).state);
        assertEquals(
                1,
                db.queryForObject(
                        "SELECT COUNT(*) FROM payment_order WHERE order_no=?",
                        Integer.class,
                        order));
    }

    @Test
    void signedQueryForAnotherPaymentCannotSettleThisBill() throws Exception {
        String number = payments.checkout(owner, order).paymentNo;
        channelReplies(method -> success(number + "9", "TRADE_SUCCESS"), CHANNEL);
        assertThrows(AdminProblem.class, () -> payments.query(owner, order));
        assertEquals(0, records());
    }

    @Test
    void absentTradeReusesItsOriginalNumberAfterTimeout() throws Exception {
        String number = payments.checkout(owner, order).paymentNo;
        expire(number);
        channelReplies(
                method ->
                        json.createObjectNode()
                                .put("code", "40004")
                                .put("sub_code", "ACQ.TRADE_NOT_EXIST"),
                CHANNEL);
        assertEquals(number, payments.checkout(owner, order).paymentNo);
        assertTrue(ledger.byNumber(number).expiresAt > System.currentTimeMillis());
        assertEquals(0, records());
    }
}
