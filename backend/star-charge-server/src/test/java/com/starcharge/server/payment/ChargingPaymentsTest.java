package com.starcharge.server.payment;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.alipay.api.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.ChargingCoupons;
import com.starcharge.server.admin.GrowthRules;
import com.starcharge.server.admin.MembershipCouponOffers.GiftCouponTerms;
import com.starcharge.server.admin.MembershipPlans;
import com.starcharge.server.admin.MembershipLevels;
import com.starcharge.server.admin.OperatorMembers;
import com.starcharge.server.admin.PointRules;
import com.starcharge.server.admin.PointRules.PublishPointRule;
import com.starcharge.server.owner.OwnerPoints;
import com.starcharge.server.owner.OwnerGrowth;
import com.starcharge.server.owner.OwnerMembershipLevels;
import com.starcharge.server.owner.OwnerMembershipLevels.LevelProgress;
import com.starcharge.server.owner.OwnerWallet.MemberSpending;
import com.starcharge.server.security.OwnerTokens;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

@SpringBootTest(
        properties = {
            "spring.datasource.url=${POINTS_IT_DB_URL:jdbc:h2:mem:payments;MODE=MySQL;DB_CLOSE_DELAY=-1}",
            "spring.datasource.username=${POINTS_IT_DB_USER:sa}",
            "spring.datasource.password=${POINTS_IT_DB_PASSWORD:}",
            "billing.worker.enabled=false",
            "payment.reconciliation-cron=-",
            "refund.reconciliation-cron=-",
            "ALIPAY_APP_ID=2026000000000000",
            "ALIPAY_SELLER_ID=2088000000000000",
            "ALIPAY_NOTIFY_URL=https://api.example.test/api/v1/payments/alipay/notify",
            "ALIPAY_H5_URL=https://h5.example.test/"
        })
@AutoConfigureMockMvc
@SqlConfig(transactionMode = SqlConfig.TransactionMode.ISOLATED)
@Sql({
    "classpath:fixtures/demo.sql",
    "classpath:fixtures/demo_equipment.sql",
    "classpath:fixtures/demo_admin.sql"
})
class ChargingPaymentsTest {
    private static final KeyPair MERCHANT = keys(), CHANNEL = keys();
    private static final AtomicInteger OWNERS = new AtomicInteger();
    @Autowired MockMvc http;
    @Autowired ChargingPayments payments;
    @Autowired MembershipPurchases memberships;
    @Autowired MembershipPlans plans;
    @Autowired ChargingCoupons coupons;
    @Autowired MembershipPayments memberPayments;
    @Autowired com.starcharge.server.owner.OwnerWallet wallet;
    @Autowired PaymentLedger ledger;
    @Autowired OwnerPoints points;
    @Autowired PointRules pointRules;
    @Autowired GrowthRules growthRules;
    @Autowired OwnerGrowth growth;
    @Autowired MembershipLevels levelGuides;
    @Autowired OwnerMembershipLevels personalLevels;
    final List<String> growthRequests = new ArrayList<>();
    @Autowired RefundLedger refunds;
    @Autowired RefundWorker refundWorker;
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
        tradeNo = String.format(Locale.ROOT, "20261129%019d", owner);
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
        f.put("gmt_payment", "2026-11-10 23:59:30");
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
                                Arrays.stream(query.split("&"))
                                                .filter(q -> q.startsWith("method="))
                                                .findFirst()
                                                .get()
                                                .substring(7)
                                                .replace('.', '_')
                                        + "_response";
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
        db.update("DELETE FROM member_growth_entry WHERE order_no=?", order);
        for (String request : growthRequests)
            db.update("DELETE FROM member_growth_rule WHERE request_id=?", request);
        db.update(
                "DELETE FROM member_point_entry WHERE purchase_id IN (SELECT id FROM member_purchase WHERE owner_id=?)",
                owner);
        db.update(
                "DELETE FROM refund_record WHERE refund_no IN (SELECT refund_no FROM refund_order"
                        + " WHERE order_no=?)",
                order);
        db.update("DELETE FROM refund_order WHERE order_no=?", order);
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
    void signedPaymentConfirmationPreservesChannelTime() {
        String number = payments.checkout(owner, order).paymentNo;
        ledger.apply(notification(number, "5.46"));
        assertEquals(
                java.time.Instant.parse("2026-11-10T15:59:30Z").toEpochMilli(),
                db.queryForObject(
                                "SELECT channel_ms FROM payment_record WHERE payment_no=?",
                                Long.class,
                                number)
                        .longValue());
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

    private String payBill() {
        String payment = payments.checkout(owner, order).paymentNo;
        ledger.apply(notification(payment, "5.46"));
        return payment;
    }

    private RefundController.RefundApplication application(String amount) {
        RefundController.RefundApplication body = new RefundController.RefundApplication();
        body.amount = new BigDecimal(amount);
        body.reason = "费用复核";
        body.requestId = UUID.randomUUID();
        return body;
    }

    private RefundLedger.RefundItem decide(String refund, boolean approve) {
        long admin =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        long station =
                db.queryForObject(
                        "SELECT station_id FROM charge_order WHERE order_no=?", Long.class, order);
        RefundController.RefundDecision decision = new RefundController.RefundDecision();
        decision.approve = approve;
        decision.note = "核对完成";
        return refunds.review(admin, station, refund, decision);
    }

    private void checkAgain(String refund) {
        db.update("UPDATE refund_order SET next_check_ms=0 WHERE refund_no=?", refund);
        refundWorker.process(refund);
    }

    private RefundLedger.RefundHistory history() {
        return refunds.owner(owner, order, Long.MAX_VALUE, 20);
    }

    @Test
    void refundReservationIsIdempotentAndReleasedByRejection() {
        payBill();
        RefundController.RefundApplication body = application("2.46");
        String refund = refunds.apply(owner, order, body).refundNo;
        assertEquals(refund, refunds.apply(owner, order, body).refundNo);
        assertThrows(AdminProblem.class, () -> refunds.apply(owner, order, application("3.01")));
        assertThrows(AdminProblem.class, () -> refunds.apply(owner + 100, order, body));
        assertEquals("REJECTED", decide(refund, false).state);
        assertEquals("REJECTED", decide(refund, false).state);
        assertThrows(AdminProblem.class, () -> decide(refund, true));
        assertEquals(0, new BigDecimal("5.46").compareTo(history().available));
    }

    @Test
    void partialRefundNeedsSignedPerRequestAmountAndIdentifiers() throws Exception {
        activateForPoints("DEMO_A", "7");
        String payment = payBill();
        String refund = refunds.apply(owner, order, application("2.00")).refundNo;
        decide(refund, true);
        AtomicInteger queries = new AtomicInteger();
        channelReplies(
                method -> {
                    ObjectNode response = success(payment, "TRADE_SUCCESS");
                    if (method.equals("alipay_trade_refund_response"))
                        return response.put("refund_fee", "5.46").put("fund_change", "Y");
                    int n = queries.incrementAndGet();
                    return response.put("refund_status", "REFUND_SUCCESS")
                            .put("out_request_no", n == 1 ? "wrong" : refund)
                            .put("refund_amount", n == 2 ? "5.46" : "2.00");
                },
                CHANNEL);
        refundWorker.process(refund);
        assertEquals("PROCESSING", history().items.get(0).state);
        checkAgain(refund);
        checkAgain(refund);
        assertEquals("PROCESSING", history().items.get(0).state);
        assertEquals("5", points.list(owner, null, null, 10).accounts.get(0).balance);
        checkAgain(refund);
        checkAgain(refund);
        assertEquals("REFUNDED", history().items.get(0).state);
        assertEquals("3", points.list(owner, null, null, 10).accounts.get(0).balance);
        assertEquals(3, queries.get());
        assertEquals(0, new BigDecimal("2.00").compareTo(history().refunded));
        assertEquals(
                1,
                db.queryForObject(
                        "SELECT COUNT(*) FROM refund_record WHERE refund_no=?",
                        Integer.class,
                        refund));
    }

    @Test
    void badRefundSignatureRetainsReservationUntilVerified() throws Exception {
        String payment = payBill();
        String refund = refunds.apply(owner, order, application("5.46")).refundNo;
        decide(refund, true);
        channelReplies(
                method ->
                        success(payment, "TRADE_SUCCESS")
                                .put("out_request_no", refund)
                                .put("refund_status", "REFUND_SUCCESS")
                                .put("refund_amount", "5.46"),
                MERCHANT);
        refundWorker.process(refund);
        checkAgain(refund);
        assertEquals("PROCESSING", history().items.get(0).state);
        assertNotNull(history().items.get(0).lastIssue);
        assertEquals(0, history().available.signum());
        assertEquals(0, history().refunded.signum());
    }

    private MembershipPurchases.PurchaseRequest plan(String tenant, int days) {
        String key = UUID.randomUUID().toString();
        db.update(
                "INSERT INTO"
                    + " member_plan(tenant_id,request_id,name,price,duration_days,benefits,published)"
                    + " SELECT id,?,'体验会员',19.90,?,'原权益',TRUE FROM operator_tenant WHERE"
                    + " tenant_code=?",
                key,
                days,
                tenant);
        MembershipPurchases.PurchaseRequest request = new MembershipPurchases.PurchaseRequest();
        request.planId =
                db.queryForObject("SELECT id FROM member_plan WHERE request_id=?", Long.class, key);
        request.expectedRevision = 1;
        request.requestId = UUID.randomUUID().toString();
        return request;
    }

    private AlipaySandbox.Trade memberTrade(String number, String trade) {
        return new AlipaySandbox.Trade(number, trade, "TRADE_SUCCESS", "19.90");
    }

    private String activateForPoints(String tenant, String suffix) {
        String purchase = memberships.create(owner, plan(tenant, 7)).purchaseNo;
        memberships.prepare(owner, purchase);
        memberships.apply(memberTrade(purchase, tradeNo + suffix));
        return purchase;
    }

    @Test
    void spendingCountsOnlyBookedPaymentsAndRefundsEvenAfterReplay(
            @Autowired OperatorMembers members) {
        long tenant =
                db.queryForObject(
                        "SELECT tenant_id FROM charge_order WHERE order_no=?", Long.class, order);
        long actor =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        String purchase = memberships.create(owner, plan("DEMO_A", 7)).purchaseNo;
        memberships.prepare(owner, purchase);
        assertEquals("0.00", members.spending(actor, tenant, owner).summary.paid.toPlainString());
        String payment = payBill();
        ledger.apply(notification(payment, "5.46"));
        AlipaySandbox.Trade receipt = memberTrade(purchase, tradeNo + "1");
        memberships.apply(receipt);
        memberships.apply(receipt);
        RefundLedger.Work first = pointRefund("2.00");
        MemberSpending paid = members.spending(actor, tenant, owner);
        assertEquals(1, paid.chargingCount);
        assertEquals(1, paid.membershipCount);
        assertEquals(0, paid.refundCount);
        assertEquals("25.36", paid.summary.getNetPaid().toPlainString());
        refunds.settle(first, null);
        refunds.settle(first, null);
        MemberSpending partial = members.spending(actor, tenant, owner);
        assertEquals(1, partial.refundCount);
        assertEquals("23.36", partial.summary.getNetPaid().toPlainString());
        refunds.settle(pointRefund("3.46"), null);
        MemberSpending full = members.spending(actor, tenant, owner);
        assertEquals(2, full.refundCount);
        assertEquals("5.46", full.summary.refunded.toPlainString());
        assertEquals("19.90", full.summary.getNetPaid().toPlainString());
        assertEquals(
                wallet.list(owner, tenant, null, null, 1).summary.getNetPaid(),
                full.summary.getNetPaid());
    }

    private MembershipPurchases.PurchaseRequest giftPlan(String tenant, int gift) {
        MembershipPurchases.PurchaseRequest request = plan(tenant, 30);
        db.update("UPDATE member_plan SET gift_points=? WHERE id=?", gift, request.planId);
        return request;
    }

    private MembershipPurchases.PurchaseRequest couponPlan(int gift) {
        long actor =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        long tenant =
                db.queryForObject(
                        "SELECT tenant_id FROM charge_order WHERE order_no=?", Long.class, order);
        GiftCouponTerms coupon = new GiftCouponTerms();
        coupon.stationId =
                db.queryForObject(
                        "SELECT station_id FROM charge_order WHERE order_no=?",
                        BigDecimal.class,
                        order);
        coupon.name = "会员赠券";
        coupon.amount = new BigDecimal("2.00");
        coupon.minimumAmount = new BigDecimal("3.00");
        coupon.validDays = BigDecimal.valueOf(7);
        MembershipPlans.NewMemberPlan terms = new MembershipPlans.NewMemberPlan();
        terms.name = "赠券月卡";
        terms.price = new BigDecimal("19.90");
        terms.benefits = "赠券权益";
        terms.durationDays = BigDecimal.valueOf(30);
        terms.giftPoints = BigDecimal.valueOf(gift);
        terms.requestId = UUID.randomUUID().toString();
        terms.setGiftCoupon(coupon);
        MembershipPlans.MemberPlan saved = plans.create(actor, tenant, terms);
        MembershipPurchases.PurchaseRequest request = new MembershipPurchases.PurchaseRequest();
        request.planId = Long.valueOf(saved.id);
        request.expectedRevision =
                plans.publish(actor, tenant, request.planId, saved.revision, true).revision;
        request.requestId = UUID.randomUUID().toString();
        return request;
    }

    private void releaseRule(int expected, int rate, Long start) {
        long admin =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        long tenant =
                db.queryForObject(
                        "SELECT tenant_id FROM charge_order WHERE order_no=?", Long.class, order);
        PublishPointRule request = new PublishPointRule();
        request.requestId = UUID.randomUUID().toString();
        request.pointsPerYuan = BigDecimal.valueOf(rate);
        request.expectedVersion = BigDecimal.valueOf(expected);
        request.effectiveAt = start == null ? null : BigDecimal.valueOf(start);
        pointRules.publish(admin, tenant, request);
    }

    @Test
    @Transactional
    void pointRuleRefundsRetainOriginalMultiplierAfterPause() {
        activateForPoints("DEMO_A", "1");
        releaseRule(0, 3, null);
        String paid = payBill();
        releaseRule(1, 0, null);
        ledger.apply(notification(paid, "5.46"));
        assertEquals("15", points.list(owner, null, null, 10).accounts.get(0).balance);
        refunds.settle(pointRefund("0.20"), null);
        assertEquals(1, points.list(owner, null, null, 10).items.size());
        RefundLedger.Work crossing = pointRefund("0.30");
        refunds.settle(crossing, null);
        refunds.settle(crossing, null);
        refunds.settle(pointRefund("4.96"), null);
        OwnerPoints.PointPage full = points.list(owner, null, null, 10);
        assertEquals("0", full.accounts.get(0).balance);
        assertEquals(3, full.items.size());
        assertEquals("-12", full.items.get(0).delta);
        assertEquals("-3", full.items.get(1).delta);
        assertTrue(
                full.items.stream()
                        .allMatch(entry -> entry.ruleVersion == 1 && entry.pointsPerYuan == 3));
    }

    @Test
    @Transactional
    void pointRuleDefaultRefundIgnoresFutureAndNewerVersions() {
        activateForPoints("DEMO_A", "1");
        releaseRule(0, 7, System.currentTimeMillis() + 60_000);
        payBill();
        releaseRule(1, 100, null);
        refunds.settle(pointRefund("5.46"), null);
        OwnerPoints.PointPage full = points.list(owner, null, null, 10);
        assertEquals("0", full.accounts.get(0).balance);
        assertEquals("-5", full.items.get(0).delta);
        assertTrue(
                full.items.stream()
                        .allMatch(entry -> entry.ruleVersion == 0 && entry.pointsPerYuan == 1));
    }

    @Test
    @Transactional
    void pointRulePauseNeverBackfillsEvenAfterResuming() {
        activateForPoints("DEMO_A", "1");
        releaseRule(0, 0, null);
        String paid = payBill();
        releaseRule(1, 5, null);
        ledger.apply(notification(paid, "5.46"));
        refunds.settle(pointRefund("5.46"), null);
        assertTrue(points.list(owner, null, null, 10).items.isEmpty());
        assertEquals(1, records());
    }

    @Test
    void pointRulePaymentWaitsBeforeRecordingItsTimeAndIgnoresAnAbortedPublication(
            @Autowired PlatformTransactionManager manager) throws Exception {
        activateForPoints("DEMO_A", "1");
        String number = payments.checkout(owner, order).paymentNo;
        AlipaySandbox.Trade trade = notification(number, "5.46");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch published = new CountDownLatch(1),
                release = new CountDownLatch(1),
                started = new CountDownLatch(1);
        try {
            Future<?> writer =
                    pool.submit(
                            () ->
                                    new TransactionTemplate(manager)
                                            .executeWithoutResult(
                                                    status -> {
                                                        releaseRule(0, 9, null);
                                                        published.countDown();
                                                        try {
                                                            assertTrue(
                                                                    release.await(
                                                                            10, TimeUnit.SECONDS));
                                                        } catch (InterruptedException interrupted) {
                                                            throw new AssertionError(interrupted);
                                                        }
                                                        status.setRollbackOnly();
                                                    }));
            assertTrue(published.await(10, TimeUnit.SECONDS));
            Future<?> payment =
                    pool.submit(
                            () -> {
                                started.countDown();
                                ledger.apply(trade);
                            });
            assertTrue(started.await(10, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> payment.get(200, TimeUnit.MILLISECONDS));
            long releasedAt = System.currentTimeMillis();
            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            payment.get(10, TimeUnit.SECONDS);
            OwnerPoints.PointEntry entry = points.list(owner, null, null, 1).items.get(0);
            assertTrue(entry.recordedAt >= releasedAt);
            assertEquals(0, entry.ruleVersion);
            assertEquals("5", entry.delta);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private void publishGrowth(int expected, int rate) {
        GrowthRules.PublishGrowthRule request = new GrowthRules.PublishGrowthRule();
        request.requestId = UUID.randomUUID().toString();
        request.expectedVersion = BigDecimal.valueOf(expected);
        request.growthPerYuan = BigDecimal.valueOf(rate);
        long tenant =
                db.queryForObject(
                        "SELECT tenant_id FROM charge_order WHERE order_no=?", Long.class, order);
        long actor =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        growthRules.publish(actor, tenant, request);
        growthRequests.add(request.requestId);
    }

    private long publishLevels(String operator, int expected, int... thresholds) {
        long tenant =
                db.queryForObject(
                        "SELECT id FROM operator_tenant WHERE tenant_code=?", Long.class, operator);
        long actor =
                db.queryForObject(
                        "SELECT admin_id FROM sys_admin_tenant WHERE tenant_id=?",
                        Long.class,
                        tenant);
        MembershipLevels.PublishLevels request = new MembershipLevels.PublishLevels();
        request.requestId = UUID.randomUUID().toString();
        request.expectedRevision = BigDecimal.valueOf(expected);
        request.levels = new ArrayList<>();
        for (int threshold : thresholds) {
            MembershipLevels.LevelInput level = new MembershipLevels.LevelInput();
            level.name = "等级 " + threshold;
            level.minGrowth = BigDecimal.valueOf(threshold);
            level.description = "公开条款 " + threshold;
            request.levels.add(level);
        }
        levelGuides.publish(actor, tenant, request);
        return tenant;
    }

    private LevelProgress progress(long tenant) {
        return personalLevels.list(owner, tenant, 0, 1).items.get(0);
    }

    @Test
    @Transactional
    void directoryFiltersBeforePagingAndMatchesPersonalLevelsAfterRefunds(
            @Autowired OperatorMembers directory) {
        long tenant = publishLevels("DEMO_A", 0, 0, 12, 15);
        long actor =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        memberships.create(owner, giftPlan("DEMO_A", 80));
        for (String phone : Arrays.asList("13828800001", "13828800002")) {
            db.update("INSERT INTO charge_owner(phone,password_hash) VALUES(?,'fixture')", phone);
            memberships.create(
                    db.queryForObject(
                            "SELECT id FROM charge_owner WHERE phone=?", Long.class, phone),
                    plan("DEMO_A", 7));
        }
        publishGrowth(0, 3);
        payBill();
        OperatorMembers.MemberDirectoryPage base =
                directory.list(actor, tenant, 1, 1, owner - 1, 1);
        assertEquals("138****0001", base.items.get(0).maskedPhone);
        assertEquals(base.items.get(0).ownerId, base.nextAfterId);
        assertEquals(
                "138****0002",
                directory
                        .list(actor, tenant, 1, 1, Long.parseLong(base.nextAfterId), 1)
                        .items
                        .get(0)
                        .maskedPhone);
        OperatorMembers.DirectoryMember top =
                directory.list(actor, tenant, 3, 1, owner - 1, 1).items.get(0);
        assertEquals(progress(tenant).balance, top.balance);
        assertEquals(progress(tenant).currentLevel.rank, top.levelRank.intValue());
        refunds.settle(pointRefund("0.50"), null);
        OperatorMembers.DirectoryMember silver =
                directory.list(actor, tenant, 2, 1, owner - 1, 1).items.get(0);
        assertEquals("12", silver.balance);
        assertEquals(progress(tenant).currentLevel.rank, silver.levelRank.intValue());
        assertTrue(directory.list(actor, tenant, 3, 1, owner - 1, 1).items.isEmpty());
    }

    @Test
    @Transactional
    void personalLevelsFollowVerifiedRefundsAndRepublishedThresholdsWithoutGrantingMembership() {
        long tenant = publishLevels("DEMO_A", 0, 0, 11, 15);
        long other = publishLevels("DEMO_B", 0, 0, 3);
        publishGrowth(0, 3);
        assertEquals("11", progress(tenant).nextLevel.remainingGrowth);
        payBill();
        assertEquals(3, progress(tenant).currentLevel.rank);
        assertNull(progress(tenant).nextLevel);
        assertEquals("0", progress(other).balance);
        assertEquals("0", personalLevels.list(owner + 100000, tenant, 0, 1).items.get(0).balance);
        refunds.settle(pointRefund("0.20"), null);
        assertEquals("15", progress(tenant).balance);
        refunds.settle(pointRefund("0.30"), null);
        LevelProgress downgraded = progress(tenant);
        assertEquals("12", downgraded.balance);
        assertEquals(2, downgraded.currentLevel.rank);
        assertEquals("3", downgraded.nextLevel.remainingGrowth);
        publishLevels("DEMO_A", 1, 0, 13);
        assertEquals(2, progress(tenant).revision);
        assertEquals(1, progress(tenant).currentLevel.rank);
        assertEquals("1", progress(tenant).nextLevel.remainingGrowth);
        publishLevels("DEMO_A", 2);
        assertTrue(personalLevels.list(owner, tenant, 0, 1).items.isEmpty());
        assertEquals("12", growth.list(owner, tenant, null, 1).accounts.get(0).balance);
        refunds.settle(pointRefund("4.96"), null);
        publishLevels("DEMO_A", 3, 0, 12);
        assertEquals("0", progress(tenant).balance);
        assertEquals("12", progress(tenant).nextLevel.remainingGrowth);
        assertEquals(
                0,
                db.queryForObject(
                                "SELECT COUNT(*) FROM member_purchase WHERE owner_id=?",
                                Integer.class,
                                owner)
                        .intValue());
    }

    @Test
    @Transactional
    void personalLevelsIgnorePurchasedPointsAndPreserveLargeGrowthBalances(
            @Autowired OwnerTokens tokens, @Autowired OperatorMembers directory) throws Exception {
        long tenant = publishLevels("DEMO_A", 0, 0, 5);
        String purchase = memberships.create(owner, giftPlan("DEMO_A", 80)).purchaseNo;
        memberships.prepare(owner, purchase);
        memberships.apply(memberTrade(purchase, tradeNo + "1"));
        assertEquals("80", points.list(owner, tenant, null, 1).accounts.get(0).balance);
        assertEquals("5", progress(tenant).nextLevel.remainingGrowth);
        publishGrowth(0, 1);
        String payment = payBill();
        db.update(
                "UPDATE member_growth_entry SET growth_delta=9007199254740993 WHERE earn_payment_no=?",
                payment);
        long actor =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        assertEquals(
                "9007199254740993",
                directory.list(actor, tenant, 2, 1, owner - 1, 1).items.get(0).balance);
        http.perform(
                        get("/api/v1/owners/membership-levels")
                                .header("Authorization", "Bearer " + tokens.issue(owner))
                                .param("tenantId", String.valueOf(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].balance").value("9007199254740993"))
                .andExpect(jsonPath("$.data.items[0].currentLevel.rank").value(2))
                .andExpect(
                        jsonPath("$.data.items[0].nextLevel")
                                .value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void growthEarnsOnceWithoutAMembershipAndReversesTheOriginalRate(@Autowired OwnerTokens tokens)
            throws Exception {
        publishGrowth(0, 3);
        String number = payments.checkout(owner, order).paymentNo;
        assertThrows(AdminProblem.class, () -> ledger.apply(notification(number, "6.46")));
        assertTrue(growth.list(owner, null, null, 10).accounts.isEmpty());
        AlipaySandbox.Trade trade = notification(number, "5.46");
        racePointEvents(Collections.nCopies(4, () -> ledger.apply(trade)));
        assertEquals("15", growth.list(owner, null, null, 10).accounts.get(0).balance);
        assertTrue(points.list(owner, null, null, 10).accounts.isEmpty());
        publishGrowth(1, 0);
        ledger.apply(trade);
        refunds.settle(pointRefund("0.20"), null);
        assertEquals(1, growth.list(owner, null, null, 10).items.size());
        RefundLedger.Work crossing = pointRefund("0.30");
        refunds.settle(crossing, null);
        refunds.settle(crossing, null);
        assertEquals("12", growth.list(owner, null, null, 10).accounts.get(0).balance);
        refunds.settle(pointRefund("4.96"), null);
        OwnerGrowth.GrowthPage full = growth.list(owner, null, null, 10);
        assertEquals("0", full.accounts.get(0).balance);
        assertEquals(3, full.items.size());
        assertEquals("-12", full.items.get(0).delta);
        assertEquals("-3", full.items.get(1).delta);
        assertTrue(
                full.items.stream()
                        .allMatch(
                                entry ->
                                        entry.ruleVersion == 1
                                                && entry.growthPerYuan == 3
                                                && entry.orderNo.equals(order)));
        String path = "/api/v1/owners/growth", auth = "Bearer " + tokens.issue(owner);
        http.perform(get(path)).andExpect(status().isUnauthorized());
        http.perform(get(path).header("Authorization", auth).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].amount").value("4.96"))
                .andExpect(jsonPath("$.data.nextBeforeId").value(full.items.get(0).id));
        http.perform(
                        get(path)
                                .header("Authorization", auth)
                                .param("beforeId", full.items.get(0).id))
                .andExpect(jsonPath("$.data.items[0].sourceNo").value(crossing.refundNo))
                .andExpect(jsonPath("$.data.items[1].delta").value("15"));
        http.perform(get(path).header("Authorization", auth).param("tenantId", "9999999"))
                .andExpect(jsonPath("$.data.items").isEmpty());
        assertTrue(growth.list(owner + 100000, null, null, 10).accounts.isEmpty());
        for (String query : Arrays.asList("tenantId=0", "beforeId=0", "size=101"))
            http.perform(get(path + "?" + query).header("Authorization", auth))
                    .andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    void growthNeverBackfillsUnconfiguredOrPausedPayments() {
        String number = payBill();
        publishGrowth(0, 4);
        ledger.apply(notification(number, "5.46"));
        refunds.settle(pointRefund("5.46"), null);
        assertTrue(growth.list(owner, null, null, 10).accounts.isEmpty());
    }

    @Test
    @Transactional
    void growthPauseDoesNotStopMembershipPointsOrAccrueLater() {
        publishGrowth(0, 0);
        activateForPoints("DEMO_A", "1");
        String number = payBill();
        publishGrowth(1, 100);
        ledger.apply(notification(number, "5.46"));
        assertEquals("5", points.list(owner, null, null, 10).accounts.get(0).balance);
        refunds.settle(pointRefund("5.46"), null);
        assertTrue(growth.list(owner, null, null, 10).items.isEmpty());
    }

    @Test
    @Transactional
    void growthDoesNotCountMembershipPurchaseOrSubYuanPayment() {
        publishGrowth(0, 100);
        activateForPoints("DEMO_A", "1");
        assertTrue(growth.list(owner, null, null, 10).items.isEmpty());
        db.update(
                "UPDATE charge_bill SET electricity_fee=0.99,service_fee=0,discount_amount=0,payable=0.99 WHERE order_no=?",
                order);
        String number = payments.checkout(owner, order).paymentNo;
        ledger.apply(notification(number, "0.99"));
        refunds.settle(pointRefund("0.99"), null);
        assertTrue(growth.list(owner, null, null, 10).accounts.isEmpty());
    }

    @Test
    void growthRollsBackWithCashAndSerializesCompetingRefunds(
            @Autowired PlatformTransactionManager manager) throws Exception {
        publishGrowth(0, 7);
        TransactionTemplate tx = new TransactionTemplate(manager);
        String number = payments.checkout(owner, order).paymentNo;
        AlipaySandbox.Trade trade = notification(number, "5.46");
        tx.executeWithoutResult(
                status -> {
                    ledger.apply(trade);
                    status.setRollbackOnly();
                });
        assertEquals(0, records());
        assertTrue(growth.list(owner, null, null, 10).items.isEmpty());
        ledger.apply(trade);
        RefundLedger.Work first = pointRefund("2.00"), second = pointRefund("3.46");
        tx.executeWithoutResult(
                status -> {
                    refunds.settle(first, null);
                    status.setRollbackOnly();
                });
        assertEquals("35", growth.list(owner, null, null, 10).accounts.get(0).balance);
        assertEquals(0, history().refunded.signum());
        racePointEvents(
                Arrays.asList(
                        () -> refunds.settle(first, null),
                        () -> refunds.settle(second, null),
                        () -> refunds.settle(first, null)));
        OwnerGrowth.GrowthPage page = growth.list(owner, null, null, 10);
        assertEquals(3, page.items.size());
        assertEquals("0", page.accounts.get(0).balance);
        assertThrows(
                DataAccessException.class,
                () ->
                        db.update(
                                "INSERT INTO member_growth_entry(tenant_id,order_no,payment_no,earn_payment_no,refund_no,rule_version,growth_delta,recorded_ms) SELECT tenant_id,order_no,payment_no,earn_payment_no,refund_no,rule_version,growth_delta,recorded_ms FROM member_growth_entry WHERE earn_payment_no=?",
                                number));
    }

    private RefundLedger.Work pointRefund(String amount) {
        String number = refunds.apply(owner, order, application(amount)).refundNo;
        decide(number, true);
        RefundLedger.Work work = refunds.claim(number, System.currentTimeMillis());
        assertNotNull(work);
        return work;
    }

    private void racePointEvents(List<Runnable> events) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(events.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Void>> results = new ArrayList<>();
            for (Runnable event : events)
                results.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    event.run();
                                    return null;
                                }));
            start.countDown();
            for (Future<Void> result : results) result.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void memberPointsUseVerifiedNetPaymentOnceAndExposeOnlyTheOwnersEntries(
            @Autowired OwnerTokens tokens) throws Exception {
        activateForPoints("DEMO_A", "1");
        String payment = payments.checkout(owner, order).paymentNo;
        assertThrows(AdminProblem.class, () -> ledger.apply(notification(payment, "6.46")));
        assertTrue(points.list(owner, null, null, 20).accounts.isEmpty());
        AlipaySandbox.Trade verified = notification(payment, "5.46");
        racePointEvents(Collections.nCopies(6, () -> ledger.apply(verified)));
        String path = "/api/v1/owners/points";
        String bearer = "Bearer " + tokens.issue(owner);
        http.perform(get(path)).andExpect(status().isUnauthorized());
        http.perform(get(path).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accounts.length()").value(1))
                .andExpect(jsonPath("$.data.accounts[0].balance").value("5"))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].delta").value("5"))
                .andExpect(jsonPath("$.data.items[0].orderNo").value(order))
                .andExpect(jsonPath("$.data.items[0].sourceNo").value(payment))
                .andExpect(jsonPath("$.data.items[0].amount").value("5.46"));
        long foreignTenant =
                db.queryForObject(
                        "SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'", Long.class);
        http.perform(
                        get(path)
                                .param("tenantId", Long.toString(foreignTenant))
                                .header("Authorization", bearer))
                .andExpect(jsonPath("$.data.items").isEmpty());
        String phone = "13888882101";
        db.update("INSERT INTO charge_owner(phone,password_hash) VALUES(?,'fixture')", phone);
        long other =
                db.queryForObject("SELECT id FROM charge_owner WHERE phone=?", Long.class, phone);
        http.perform(
                        get(path)
                                .param("ownerId", Long.toString(owner))
                                .header("Authorization", "Bearer " + tokens.issue(other)))
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.accounts").isEmpty());
        for (String invalid : Arrays.asList("?size=101", "?tenantId=0", "?beforeId=0"))
            http.perform(get(path + invalid).header("Authorization", bearer))
                    .andExpect(status().isBadRequest());
    }

    @Test
    void memberPointsConcurrentPartialRefundsRecalculateNetEvenAfterExpiry() throws Exception {
        String purchase = activateForPoints("DEMO_A", "1");
        payBill();
        db.update("UPDATE member_purchase SET starts_ms=1,ends_ms=2 WHERE purchase_no=?", purchase);
        RefundLedger.Work first = pointRefund("0.20"), second = pointRefund("0.30");
        racePointEvents(
                Arrays.asList(
                        () -> refunds.settle(first, null), () -> refunds.settle(second, null)));
        refunds.settle(first, null);
        refunds.settle(second, null);
        OwnerPoints.PointPage partial = points.list(owner, null, null, 1);
        assertEquals("4", partial.accounts.get(0).balance);
        assertEquals("-1", partial.items.get(0).delta);
        assertTrue(
                Arrays.asList(first.refundNo, second.refundNo)
                        .contains(partial.items.get(0).sourceNo));
        OwnerPoints.PointPage older =
                points.list(
                        owner,
                        Long.valueOf(partial.accounts.get(0).tenantId),
                        Long.valueOf(partial.nextBeforeId),
                        1);
        assertEquals("EARN", older.items.get(0).kind);
        assertNull(older.nextBeforeId);
        RefundLedger.Work rest = pointRefund("4.96");
        refunds.settle(rest, null);
        refunds.settle(rest, null);
        OwnerPoints.PointPage full = points.list(owner, null, null, 10);
        assertEquals("0", full.accounts.get(0).balance);
        assertEquals(3, full.items.size());
        assertEquals("REFUND", full.items.get(0).kind);
        assertEquals("4.96", full.items.get(0).amount);
        assertEquals("-4", full.items.get(0).delta);
    }

    @Test
    void memberPointsDoNotBackfillAnIneligiblePaymentOrReverseItOnRefund() {
        activateForPoints("DEMO_B", "1");
        String expired = activateForPoints("DEMO_A", "2");
        db.update("UPDATE member_purchase SET starts_ms=1,ends_ms=2 WHERE purchase_no=?", expired);
        String future = activateForPoints("DEMO_A", "4");
        long tomorrow = System.currentTimeMillis() + 86400000L;
        db.update(
                "UPDATE member_purchase SET starts_ms=?,ends_ms=? WHERE purchase_no=?",
                tomorrow,
                tomorrow + 86400000L,
                future);
        String pending = memberships.create(owner, plan("DEMO_A", 7)).purchaseNo;
        memberships.prepare(owner, pending);
        String payment = payBill();
        db.update("UPDATE member_purchase SET starts_ms=1,ends_ms=2 WHERE purchase_no=?", future);
        memberships.apply(memberTrade(pending, tradeNo + "3"));
        ledger.apply(notification(payment, "5.46"));
        refunds.settle(pointRefund("5.46"), null);
        assertTrue(points.list(owner, null, null, 20).items.isEmpty());
    }

    @Test
    void memberPointsNeverRoundUpOrRewardCouponValue() {
        activateForPoints("DEMO_A", "1");
        db.update(
                "UPDATE charge_bill SET discount_amount=5.47,payable=0.99 WHERE order_no=?", order);
        String payment = payments.checkout(owner, order).paymentNo;
        ledger.apply(notification(payment, "0.99"));
        assertEquals(1, records());
        assertTrue(points.list(owner, null, null, 20).items.isEmpty());
    }

    @Test
    void memberPointsRollBackWithTheCorrespondingPaymentAndRefund(
            @Autowired PlatformTransactionManager manager) {
        activateForPoints("DEMO_A", "1");
        String payment = payments.checkout(owner, order).paymentNo;
        AlipaySandbox.Trade trade = notification(payment, "5.46");
        TransactionTemplate transaction = new TransactionTemplate(manager);
        transaction.executeWithoutResult(
                status -> {
                    ledger.apply(trade);
                    assertEquals("5", points.list(owner, null, null, 10).accounts.get(0).balance);
                    status.setRollbackOnly();
                });
        assertEquals(0, records());
        assertTrue(points.list(owner, null, null, 10).accounts.isEmpty());
        ledger.apply(trade);
        RefundLedger.Work work = pointRefund("5.46");
        transaction.executeWithoutResult(
                status -> {
                    refunds.settle(work, null);
                    assertEquals("0", points.list(owner, null, null, 10).accounts.get(0).balance);
                    status.setRollbackOnly();
                });
        assertEquals("PROCESSING", history().items.get(0).state);
        assertEquals(1, points.list(owner, null, null, 10).items.size());
        refunds.settle(work, null);
        assertEquals("0", points.list(owner, null, null, 10).accounts.get(0).balance);
    }

    @Test
    void membershipGiftUsesThePurchaseSnapshotAndSharesAFilteredLedgerWithCharging() {
        MembershipPurchases.PurchaseRequest request = giftPlan("DEMO_A", 40);
        MembershipPurchases.MemberPurchase purchase = memberships.create(owner, request);
        db.update(
                "UPDATE member_plan SET gift_points=90,name='新名称',revision=revision+1 WHERE id=?",
                request.planId);
        assertEquals(40, memberships.create(owner, request).giftPoints);
        memberships.prepare(owner, purchase.purchaseNo);
        memberships.apply(memberTrade(purchase.purchaseNo, tradeNo + "1"));
        payBill();
        refunds.settle(pointRefund("5.46"), null);
        MembershipPurchases.MemberPurchase other = memberships.create(owner, giftPlan("DEMO_B", 9));
        memberships.prepare(owner, other.purchaseNo);
        memberships.apply(memberTrade(other.purchaseNo, tradeNo + "2"));

        long tenant = Long.parseLong(purchase.tenantId);
        OwnerPoints.PointPage page = points.list(owner, tenant, null, 2);
        assertEquals(2, page.accounts.size());
        assertEquals(
                "40",
                page.accounts.stream()
                        .filter(account -> account.tenantId.equals(purchase.tenantId))
                        .findFirst()
                        .get()
                        .balance);
        assertEquals("REFUND", page.items.get(0).kind);
        assertEquals("EARN", page.items.get(1).kind);
        OwnerPoints.PointPage tail = points.list(owner, tenant, Long.valueOf(page.nextBeforeId), 2);
        assertNull(tail.nextBeforeId);
        OwnerPoints.PointEntry gift = tail.items.get(0);
        assertEquals("MEMBERSHIP_GIFT", gift.kind);
        assertEquals("40", gift.delta);
        assertEquals(purchase.planName, gift.planName);
        assertEquals(purchase.planRevision, gift.planRevision.intValue());
        assertEquals("19.90", gift.amount);
        assertEquals(purchase.purchaseNo, gift.sourceNo);
        assertNull(gift.orderNo);
        assertNull(gift.stationName);
        assertNull(gift.ruleVersion);
        assertNull(gift.pointsPerYuan);
        assertEquals(
                "9", points.list(owner, Long.valueOf(other.tenantId), null, 2).items.get(0).delta);
        assertTrue(points.list(owner + 1000000, null, null, 10).items.isEmpty());
    }

    @Test
    void membershipGiftRollsBackWithPaymentAndCannotHaveTwoSources(
            @Autowired PlatformTransactionManager manager) {
        MembershipPurchases.MemberPurchase purchase =
                memberships.create(owner, giftPlan("DEMO_A", 60));
        memberships.prepare(owner, purchase.purchaseNo);
        AlipaySandbox.Trade trade = memberTrade(purchase.purchaseNo, tradeNo + "1");
        new TransactionTemplate(manager)
                .executeWithoutResult(
                        status -> {
                            memberships.apply(trade);
                            assertEquals(
                                    "60",
                                    points.list(owner, null, null, 10).accounts.get(0).balance);
                            status.setRollbackOnly();
                        });
        assertEquals("PENDING", memberships.detail(owner, purchase.purchaseNo).state);
        assertTrue(points.list(owner, null, null, 10).items.isEmpty());
        memberships.apply(trade);
        memberships.apply(trade);
        assertEquals(1, points.list(owner, null, null, 10).items.size());
        MembershipPurchases.MemberPurchase noGift = memberships.create(owner, plan("DEMO_A", 7));
        memberships.prepare(owner, noGift.purchaseNo);
        memberships.apply(memberTrade(noGift.purchaseNo, tradeNo + "2"));
        assertEquals(1, points.list(owner, null, null, 10).items.size());
        String insert =
                "INSERT INTO member_point_entry(purchase_id,gift_purchase_id,points_delta,recorded_ms) VALUES(?,?,1,1)";
        assertThrows(DuplicateKeyException.class, () -> db.update(insert, purchase.id, purchase.id));
        assertPointSourceRejected(() -> db.update(insert, purchase.id, noGift.id));
        assertPointSourceRejected(() -> db.update(insert, noGift.id, null));
        db.update(
                "UPDATE charge_bill SET discount_amount=5.86,payable=0.60 WHERE order_no=?", order);
        String tinyPayment = payments.checkout(owner, order).paymentNo;
        ledger.apply(notification(tinyPayment, "0.60"));
        assertPointSourceRejected(
                () ->
                        db.update(
                                "INSERT INTO member_point_entry(purchase_id,gift_purchase_id,payment_no,points_delta,recorded_ms) VALUES(?,?,?,1,1)",
                                noGift.id,
                                noGift.id,
                                tinyPayment));
    }

    private void assertPointSourceRejected(Runnable write) {
        DataAccessException rejected = assertThrows(DataAccessException.class, write::run);
        String message = rejected.getMostSpecificCause().getMessage();
        assertTrue(message.toLowerCase(Locale.ROOT).contains("ck_point_source_v23"), message);
    }

    @Test
    void membershipOrderFreezesTermsAndRejectsAStaleOrUnavailablePlan() {
        MembershipPurchases.PurchaseRequest req = plan("DEMO_A", 30);
        MembershipPurchases.MemberPurchase p = memberships.create(owner, req);
        db.update(
                "UPDATE member_plan SET published=FALSE,price=39.90,revision=2,benefits='新权益' WHERE"
                        + " id=?",
                req.planId);
        assertEquals(p.purchaseNo, memberships.create(owner, req).purchaseNo);
        assertEquals("19.90", memberships.detail(owner, p.purchaseNo).price.toPlainString());
        assertEquals("原权益", memberships.detail(owner, p.purchaseNo).benefits);
        assertThrows(AdminProblem.class, () -> memberships.detail(owner + 10000, p.purchaseNo));
        req.expectedRevision = 2;
        assertEquals(
                "PURCHASE_REQUEST_REUSED",
                assertThrows(AdminProblem.class, () -> memberships.create(owner, req)).code);
        req.requestId = UUID.randomUUID().toString();
        assertEquals(
                "PLAN_CHANGED",
                assertThrows(AdminProblem.class, () -> memberships.create(owner, req)).code);
    }

    @Test
    void membershipCouponUsesFrozenTermsAndRollsBackWithPayment(
            @Autowired PlatformTransactionManager manager) {
        MembershipPurchases.PurchaseRequest request = couponPlan(12);
        String number = memberships.create(owner, request).purchaseNo;
        db.update(
                "UPDATE member_plan SET gift_coupon_id=NULL,revision=revision+1 WHERE id=?",
                request.planId);
        memberships.prepare(owner, number);
        AlipaySandbox.Trade trade = memberTrade(number, tradeNo);
        new TransactionTemplate(manager)
                .executeWithoutResult(
                        transaction -> {
                            memberships.apply(trade);
                            assertEquals(1, coupons.list(owner, null, 10, number).items.size());
                            transaction.setRollbackOnly();
                        });
        assertEquals("PENDING", memberships.detail(owner, number).state);
        assertTrue(coupons.list(owner, null, 10, number).items.isEmpty());
        assertTrue(points.list(owner, null, null, 10).items.isEmpty());
        MembershipPurchases.MemberPurchase paid = memberships.apply(trade);
        memberships.apply(trade);
        ChargingCoupons.Coupon issued = coupons.list(owner, null, 10, number).items.get(0);
        assertEquals("MEMBERSHIP", issued.sourceKind);
        assertEquals(number, issued.membershipPurchaseNo);
        assertEquals("2.00", issued.amount.toPlainString());
        assertEquals(paid.paidAt.longValue(), issued.issuedAt);
        assertEquals(7 * 86400000L, issued.expiresAt - issued.issuedAt);
        assertTrue(coupons.list(owner + 1000000, null, 10, number).items.isEmpty());
        long foreignStation =
                db.queryForObject(
                        "SELECT MIN(s.id) FROM charge_station s JOIN operator_tenant t ON t.id=s.tenant_id WHERE t.tenant_code='DEMO_B'",
                        Long.class);
        DataAccessException wrongStation =
                assertThrows(
                        DataAccessException.class,
                        () ->
                                db.update(
                                        "UPDATE charge_owner_coupon SET station_id=? WHERE coupon_no=?",
                                        foreignStation,
                                        issued.couponNo));
        assertTrue(
                wrongStation
                        .getMostSpecificCause()
                        .getMessage()
                        .toLowerCase(Locale.ROOT)
                        .contains("fk_coupon_offer_station"));
        DataAccessException mixed =
                assertThrows(
                        DataAccessException.class,
                        () ->
                                db.update(
                                        "UPDATE charge_owner_coupon SET source_order=? WHERE coupon_no=?",
                                        order,
                                        issued.couponNo));
        assertTrue(
                mixed.getMostSpecificCause()
                        .getMessage()
                        .toLowerCase(Locale.ROOT)
                        .contains("ck_owner_coupon_source_v24"));
        assertThrows(
                DuplicateKeyException.class,
                () ->
                        db.update(
                                "INSERT INTO charge_owner_coupon(coupon_no,owner_id,station_id,membership_purchase_no,gift_coupon_id,name,amount,minimum_amount,issued_ms,expires_ms) SELECT ?,owner_id,station_id,membership_purchase_no,gift_coupon_id,name,amount,minimum_amount,issued_ms,expires_ms FROM charge_owner_coupon WHERE coupon_no=?",
                                UUID.randomUUID().toString(),
                                issued.couponNo));
    }

    @Test
    void membershipQueryAndSignedNotificationsGrantOnlyOnePaidTerm() throws Exception {
        String number = memberships.create(owner, couponPlan(23)).purchaseNo;
        MembershipPayments.MembershipCheckout checkout = memberPayments.checkout(owner, number);
        assertTrue(
                URLDecoder.decode(checkout.checkoutUrl, "UTF-8").contains("?membership=" + number));
        channelReplies(
                method -> success(number, "TRADE_SUCCESS").put("total_amount", "19.90"), CHANNEL);
        MembershipPurchases.MemberPurchase p = memberPayments.query(owner, number);
        assertEquals("PAID", p.state);
        Map<String, String> fields = signedFields(number, "19.90");
        for (int i = 0; i < 2; i++) {
            StringJoiner form = new StringJoiner("&");
            for (Map.Entry<String, String> f : fields.entrySet())
                form.add(f.getKey() + "=" + URLEncoder.encode(f.getValue(), "UTF-8"));
            http.perform(
                            post("/api/v1/payments/alipay/notify")
                                    .contentType("application/x-www-form-urlencoded")
                                    .content(form.toString()))
                    .andExpect(status().isOk())
                    .andExpect(content().string("success"));
        }
        assertEquals(p.endsAt, memberships.detail(owner, number).endsAt);
        assertEquals(java.time.Duration.ofDays(30).toMillis(), p.endsAt - p.startsAt);
        assertNull(memberPayments.checkout(owner, number).checkoutUrl);
        assertEquals(1, coupons.list(owner, null, 10, number).items.size());
        assertEquals("23", points.list(owner, null, null, 10).accounts.get(0).balance);
        assertEquals(1, points.list(owner, null, null, 10).items.size());
        assertEquals(
                "19.90", wallet.list(owner, null, null, null, 10).summary.paid.toPlainString());
    }

    @Test
    void concurrentRenewalsChainAndKeepDifferentOperatorsIndependent() throws Exception {
        MembershipPurchases.PurchaseRequest req = giftPlan("DEMO_A", 30);
        String first = memberships.create(owner, req).purchaseNo;
        req.requestId = UUID.randomUUID().toString();
        String second = memberships.create(owner, req).purchaseNo;
        memberships.prepare(owner, first);
        memberships.prepare(owner, second);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<MembershipPurchases.MemberPurchase>> jobs =
                    Arrays.asList(
                            () -> memberships.apply(memberTrade(first, tradeNo + "1")),
                            () -> memberships.apply(memberTrade(second, tradeNo + "2")),
                            () -> memberships.apply(memberTrade(first, tradeNo + "1")),
                            () -> memberships.apply(memberTrade(second, tradeNo + "2")));
            for (Future<MembershipPurchases.MemberPurchase> f : pool.invokeAll(jobs))
                assertEquals("PAID", f.get().state);
        } finally {
            pool.shutdownNow();
        }
        MembershipPurchases.MemberPurchase a = memberships.detail(owner, first),
                b = memberships.detail(owner, second);
        assertTrue(a.endsAt.equals(b.startsAt) || b.endsAt.equals(a.startsAt));
        OwnerPoints.PointPage gifts = points.list(owner, Long.valueOf(a.tenantId), null, 10);
        assertEquals("60", gifts.accounts.get(0).balance);
        assertEquals(2, gifts.items.size());
        assertTrue(gifts.items.stream().allMatch(entry -> "MEMBERSHIP_GIFT".equals(entry.kind)));
        String third = memberships.create(owner, plan("DEMO_B", 7)).purchaseNo;
        memberships.prepare(owner, third);
        memberships.apply(memberTrade(third, tradeNo + "3"));
        MembershipPurchases.MembershipHistory history = memberships.history(owner, null, 1);
        assertEquals(2, history.memberships.size());
        assertEquals(third, history.items.get(0).purchaseNo);
        assertEquals(
                second,
                memberships
                        .history(owner, Long.valueOf(history.nextBeforeId), 1)
                        .items
                        .get(0)
                        .purchaseNo);
        assertEquals(
                Math.max(a.endsAt, b.endsAt),
                history.memberships.stream()
                        .filter(m -> m.tenantId.equals(a.tenantId))
                        .findFirst()
                        .get()
                        .memberUntil);
        assertEquals(
                "59.70", wallet.list(owner, null, null, null, 10).summary.paid.toPlainString());
    }

    @Test
    void expiredMembershipRestartsOnPaymentAndUnpaidPurchasesGiveNoRights() {
        MembershipPurchases.PurchaseRequest req = plan("DEMO_A", 7);
        String first = memberships.create(owner, req).purchaseNo;
        assertTrue(memberships.history(owner, null, 10).memberships.isEmpty());
        memberships.prepare(owner, first);
        memberships.apply(memberTrade(first, tradeNo + "1"));
        db.update(
                "UPDATE member_purchase SET starts_ms=1,ends_ms=604800001 WHERE purchase_no=?",
                first);
        assertTrue(memberships.history(owner, null, 10).memberships.isEmpty());
        req.requestId = UUID.randomUUID().toString();
        String next = memberships.create(owner, req).purchaseNo;
        memberships.prepare(owner, next);
        MembershipPurchases.MemberPurchase renewed =
                memberships.apply(memberTrade(next, tradeNo + "2"));
        assertEquals(renewed.paidAt, renewed.startsAt);
        assertEquals(java.time.Duration.ofDays(7).toMillis(), renewed.endsAt - renewed.startsAt);
    }

    @Test
    void missingChannelTradeReusesThePurchaseNumberAtCheckout() throws Exception {
        String no = memberships.create(owner, plan("DEMO_A", 30)).purchaseNo;
        memberships.prepare(owner, no);
        db.update(
                "UPDATE member_purchase SET checkout_until_ms=1,next_check_ms=1 WHERE"
                    + " purchase_no=?",
                no);
        channelReplies(
                method ->
                        json.createObjectNode()
                                .put("code", "40004")
                                .put("msg", "Business Failed")
                                .put("sub_code", "ACQ.TRADE_NOT_EXIST"),
                CHANNEL);
        memberPayments.reconcilePending();
        assertEquals("PENDING", memberships.detail(owner, no).state);
        MembershipPayments.MembershipCheckout checkout = memberPayments.checkout(owner, no);
        assertEquals(no, checkout.purchase.purchaseNo);
        assertTrue(checkout.purchase.checkoutUntil > System.currentTimeMillis());
        assertNotNull(checkout.checkoutUrl);
        assertTrue(memberships.history(owner, null, 10).memberships.isEmpty());
    }

    @Test
    void membershipRejectsWrongAmountAndCannotPayAConfirmedClosedOrder() throws Exception {
        String number = memberships.create(owner, couponPlan(80)).purchaseNo;
        memberships.prepare(owner, number);
        assertThrows(
                AdminProblem.class,
                () ->
                        memberships.apply(
                                new AlipaySandbox.Trade(number, tradeNo, "TRADE_SUCCESS", "0.01")));
        channelReplies(
                method -> success(number, "TRADE_SUCCESS").put("total_amount", "19.90"), MERCHANT);
        assertThrows(AdminProblem.class, () -> memberPayments.query(owner, number));
        assertEquals("PENDING", memberships.detail(owner, number).state);
        memberships.apply(new AlipaySandbox.Trade(number, tradeNo, "TRADE_CLOSED", "19.90"));
        assertThrows(AdminProblem.class, () -> memberships.apply(memberTrade(number, tradeNo)));
        assertTrue(memberships.history(owner, null, 10).memberships.isEmpty());
        assertTrue(coupons.list(owner, null, 10, number).items.isEmpty());
        assertTrue(points.list(owner, null, null, 10).items.isEmpty());
    }
}
