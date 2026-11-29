package com.starcharge.device;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Durable device sessions keyed by the start command, including any accepted stop. */
final class SimulatorSessions {
    private final Map<String, ObjectNode> billReplies = new LinkedHashMap<>();
    private final ObjectMapper json;
    private final Path file;
    private final String code;
    private final byte[] key;
    private final ObjectNode baseGuns;
    private final long delay, stopDelay;
    private final ObjectNode records;
    private final Map<String, ObjectNode> replies = new LinkedHashMap<>(),
            stopReplies = new LinkedHashMap<>();

    SimulatorSessions(
            ObjectMapper json,
            Path file,
            String code,
            byte[] key,
            ObjectNode guns,
            long delay,
            long stopDelay)
            throws IOException {
        this.json = json;
        this.file = file;
        this.code = code;
        this.key = key;
        this.baseGuns = guns;
        this.delay = delay;
        this.stopDelay = stopDelay;
        records =
                Files.exists(file)
                        ? (ObjectNode) json.readTree(Files.readAllBytes(file))
                        : json.createObjectNode();
    }

    static byte[] sign(byte[] key, String text) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
    }

    synchronized void command(byte[] message, long now) throws Exception {
        if (message.length > 8192) return;
        JsonNode envelope;
        try {
            envelope = json.readTree(message);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return;
        }
        if (envelope == null) return;
        String payload = envelope.path("payload").asText("");
        byte[] provided;
        try {
            provided = Base64.getDecoder().decode(envelope.path("signature").asText(""));
        } catch (IllegalArgumentException e) {
            return;
        }
        if (MessageDigest.isEqual(sign(key, "bill-reading\n" + code + "\n" + payload), provided)) {
            historicalReading(json.readTree(payload), now);
            return;
        }
        boolean stop =
                MessageDigest.isEqual(
                        sign(key, "stop-command\n" + code + "\n" + payload), provided);
        if (!stop
                && !MessageDigest.isEqual(
                        sign(key, "start-command\n" + code + "\n" + payload), provided)) return;
        JsonNode c = json.readTree(payload);
        if (c == null || !code.equals(c.path("deviceCode").asText())) return;
        String gun = c.path("gunNo").asText(),
                id = c.path("commandId").asText(),
                action = c.path("action").asText();
        if (!baseGuns.has(gun) || !c.path("expiresAt").canConvertToLong()) return;
        if (stop
                ? !("STOP".equals(action) || "QUERY_STOP".equals(action))
                : !("START".equals(action) || "QUERY".equals(action))) return;
        ObjectNode echo = json.createObjectNode().put("gunNo", gun);
        for (String field : Arrays.asList("commandId", "sessionId", "orderNo")) {
            String value = c.path(field).asText();
            try {
                if (!UUID.fromString(value).toString().equals(value)) return;
            } catch (IllegalArgumentException e) {
                return;
            }
            echo.put(field, value);
        }
        String startId = stop ? c.path("startCommandId").asText() : id;
        ObjectNode record = (ObjectNode) records.get(startId);
        if (record == null && "START".equals(action)) {
            record =
                    json.createObjectNode()
                            .put("expiresAt", c.get("expiresAt").asLong())
                            .put("readyAt", now + delay);
            record.set("receipt", echo.put("outcome", "RECEIVED"));
            store(id, record);
        }
        if (record == null) {
            (stop ? stopReplies : replies).put(id, echo.put("outcome", "UNKNOWN"));
            return;
        }
        ObjectNode receipt = (ObjectNode) record.get("receipt");
        if (!gun.equals(receipt.path("gunNo").asText())
                || !c.get("sessionId").equals(receipt.get("sessionId"))
                || !c.get("orderNo").equals(receipt.get("orderNo"))) return;
        if (stop) stopCommand(c, record, receipt, echo, now);
        else replies.put(id, receipt);
    }

    private void historicalReading(JsonNode c, long now) {
        if (c == null
                || !"QUERY_READING".equals(c.path("action").asText())
                || !code.equals(c.path("deviceCode").asText())
                || !c.path("readingAt").canConvertToLong()
                || now >= c.path("expiresAt").asLong()) return;
        ObjectNode reply = json.createObjectNode();
        for (String k : Arrays.asList("commandId", "sessionId", "orderNo", "gunNo", "readingAt")) {
            if (!c.hasNonNull(k)) return;
            reply.set(k, c.get(k));
        }
        JsonNode record = records.path(c.path("startCommandId").asText()),
                end = record.path("receipt"),
                start = record.path("startReceipt");
        if ("ENDED".equals(end.path("outcome").asText())
                && c.get("sessionId").equals(end.get("sessionId"))
                && c.get("orderNo").equals(end.get("orderNo"))
                && c.get("gunNo").equals(end.get("gunNo"))) {
            long at = c.get("readingAt").asLong();
            if (at == end.path("eventAt").asLong() && end.hasNonNull("meterKwh"))
                reply.set("meterKwh", end.get("meterKwh"));
            else if (start.hasNonNull("meterKwh")
                    && at >= start.get("eventAt").asLong()
                    && at < end.get("eventAt").asLong()) reply.put("meterKwh", meterAt(start, at));
        }
        billReplies.put(c.get("commandId").asText(), reply);
    }

    private void stopCommand(
            JsonNode cmd, ObjectNode record, ObjectNode session, ObjectNode echo, long now)
            throws IOException {
        String id = cmd.get("commandId").asText(), startId = cmd.get("startCommandId").asText();
        if (id.equals(startId)
                || (record.has("stopId") && !id.equals(record.get("stopId").asText()))) return;
        ObjectNode evidence = session.deepCopy().put("commandId", id);
        if ("STARTED".equals(session.get("outcome").asText())
                && "STOP".equals(cmd.get("action").asText())
                && now < cmd.get("expiresAt").asLong()) {
            long expires = cmd.get("expiresAt").asLong();
            if (!record.has("stopId") || expires > record.path("stopExpiresAt").asLong()) {
                ObjectNode updated =
                        record.deepCopy().put("stopId", id).put("stopExpiresAt", expires);
                if (!record.has("stopReadyAt")) updated.put("stopReadyAt", now + stopDelay);
                store(startId, updated);
            }
            evidence = echo.put("outcome", "RECEIVED");
        }
        stopReplies.put(id, evidence);
    }

    synchronized void snapshot(ObjectNode body, long now) throws IOException {
        ObjectNode guns = baseGuns.deepCopy();
        List<String> ids = iterableIds();
        for (String id : ids) {
            ObjectNode record = (ObjectNode) records.get(id),
                    receipt = (ObjectNode) record.get("receipt");
            if (!"STARTED".equals(receipt.path("outcome").asText())) continue;
            String gun = receipt.get("gunNo").asText();
            boolean fault = "FAULT".equals(baseGuns.path(gun).asText());
            boolean stopping =
                    record.has("stopId")
                            && now >= record.get("stopReadyAt").asLong()
                            && now < record.get("stopExpiresAt").asLong();
            if (fault || stopping) {
                ObjectNode ended =
                        receipt.deepCopy()
                                .put("outcome", "ENDED")
                                .put("eventAt", now)
                                .put("reason", fault ? "模拟设备因枪位故障停止供电" : "车主主动停止充电");
                ended.put("meterKwh", meterAt(receipt, now).stripTrailingZeros());
                saveReceipt(id, record, ended);
                if (record.has("stopId")) {
                    String stopId = record.get("stopId").asText();
                    stopReplies.put(stopId, ended.deepCopy().put("commandId", stopId));
                }
            } else if (baseGuns.has(gun)) guns.put(gun, "CHARGING");
        }
        for (String id : ids) {
            ObjectNode record = (ObjectNode) records.get(id),
                    receipt = (ObjectNode) record.get("receipt");
            if (!"RECEIVED".equals(receipt.get("outcome").asText())) continue;
            boolean expired = now >= record.get("expiresAt").asLong();
            if (!expired && now < record.get("readyAt").asLong()) continue;
            String gun = receipt.get("gunNo").asText();
            ObjectNode next = receipt.deepCopy().put("eventAt", now);
            if (expired || !"IDLE".equals(guns.path(gun).asText())) {
                next.put("outcome", "REJECTED")
                        .put("reason", expired ? "启动指令已过期，设备未供电" : "枪位不可用，设备未供电");
            } else {
                next.put("outcome", "STARTED").put("meterKwh", lastMeter(gun).stripTrailingZeros());
                guns.put(gun, "CHARGING");
            }
            saveReceipt(id, record, next);
        }
        body.set("guns", guns);
        takeReply(body, "startReceipt", replies);
        takeReply(body, "stopReceipt", stopReplies);
        takeReply(body, "billReading", billReplies);
    }

    private void takeReply(ObjectNode body, String field, Map<String, ObjectNode> queue) {
        Iterator<ObjectNode> pending = queue.values().iterator();
        if (pending.hasNext()) {
            body.set(field, pending.next());
            pending.remove();
        }
    }

    // The simulator supplies 240 V at 15 A (3.6 kW). The journal fixes the time and meter origin
    // across restarts.
    private BigDecimal meterAt(JsonNode start, long now) {
        return start.get("meterKwh")
                .decimalValue()
                .add(BigDecimal.valueOf(Math.max(0, now - start.get("eventAt").asLong()), 6))
                .setScale(3, RoundingMode.DOWN);
    }

    private BigDecimal lastMeter(String gun) {
        BigDecimal last = BigDecimal.ZERO;
        for (JsonNode record : records) {
            JsonNode receipt = record.get("receipt");
            if ("ENDED".equals(receipt.path("outcome").asText())
                    && gun.equals(receipt.path("gunNo").asText())
                    && receipt.path("meterKwh").isNumber())
                last = last.max(receipt.get("meterKwh").decimalValue());
        }
        return last;
    }

    synchronized List<ObjectNode> meterSamples(long now) {
        List<ObjectNode> samples = new ArrayList<>();
        for (JsonNode record : records) {
            JsonNode receipt = record.get("receipt");
            String gun = receipt.get("gunNo").asText();
            if (!"STARTED".equals(receipt.get("outcome").asText())
                    || !baseGuns.has(gun)
                    || now < receipt.get("eventAt").asLong()) continue;
            samples.add(
                    json.createObjectNode()
                            .put("orderNo", receipt.get("orderNo").asText())
                            .put("sessionId", receipt.get("sessionId").asText())
                            .put("gunNo", gun)
                            .put("sampledAt", now)
                            .put("meterKwh", meterAt(receipt, now))
                            .put("powerKw", new BigDecimal("3.6"))
                            .put("voltageV", 240)
                            .put("currentA", 15));
        }
        return samples;
    }

    private void saveReceipt(String id, ObjectNode record, ObjectNode receipt) throws IOException {
        ObjectNode updated = record.deepCopy();
        if ("ENDED".equals(receipt.path("outcome").asText())
                && "STARTED".equals(record.path("receipt").path("outcome").asText()))
            updated.set("startReceipt", record.get("receipt"));
        updated.set("receipt", receipt);
        store(id, updated);
        replies.put(id, receipt);
    }

    private List<String> iterableIds() {
        List<String> ids = new ArrayList<>();
        records.fieldNames().forEachRemaining(ids::add);
        return ids;
    }

    private void store(String id, ObjectNode value) throws IOException {
        ObjectNode updated = records.deepCopy();
        updated.set(id, value);
        Path temp = Files.createTempFile(file.getParent(), "session-", ".tmp");
        try {
            Files.write(
                    temp,
                    json.writeValueAsBytes(updated),
                    StandardOpenOption.WRITE,
                    StandardOpenOption.SYNC);
            Files.move(
                    temp,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            records.set(id, value);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
