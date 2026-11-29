package com.starcharge.device;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.*;

class SimulatorSessionsTest {
    @TempDir Path dir;
    private final ObjectMapper json = new ObjectMapper();
    private final byte[] key = new byte[32];

    private SimulatorSessions open() throws Exception {
        return open("IDLE");
    }

    private SimulatorSessions open(String state) throws Exception {
        return new SimulatorSessions(
                json,
                dir.resolve("device.json"),
                "A",
                key,
                json.createObjectNode().put("01", state),
                10);
    }

    private ObjectNode command() {
        ObjectNode c =
                json.createObjectNode()
                        .put("action", "START")
                        .put("gunNo", "01")
                        .put("expiresAt", 100)
                        .put("deviceCode", "A");
        for (String id : Arrays.asList("orderNo", "sessionId", "commandId"))
            c.put(id, UUID.randomUUID().toString());
        return c;
    }

    private byte[] envelope(ObjectNode c, byte[] signingKey) throws Exception {
        String s = c.toString();
        return json.writeValueAsBytes(
                json.createObjectNode()
                        .put("payload", s)
                        .put(
                                "signature",
                                Base64.getEncoder()
                                        .encodeToString(
                                                SimulatorSessions.sign(
                                                        signingKey, "start-command\nA\n" + s))));
    }

    private ObjectNode snapshot(SimulatorSessions sessions, long now) throws Exception {
        ObjectNode report = json.createObjectNode();
        sessions.snapshot(report, now);
        return report;
    }

    @Test
    void validatesSignatureAndReplaysTheSameDurableStartAfterRestart() throws Exception {
        SimulatorSessions device = open();
        ObjectNode c = command();
        byte[] wrong = key.clone();
        wrong[0] = 9;
        device.command(envelope(c, wrong), 10);
        assertFalse(snapshot(device, 10).has("startReceipt"));
        device.command(envelope(c, key), 11);
        assertEquals("RECEIVED", snapshot(device, 12).at("/startReceipt/outcome").asText());
        ObjectNode started = snapshot(device, 21);
        assertEquals("STARTED", started.at("/startReceipt/outcome").asText());
        assertEquals("CHARGING", started.at("/guns/01").asText());
        device = open();
        device.command(envelope(c, key), 110);
        assertEquals(started.toString(), snapshot(device, 110).toString());
        device.command(envelope(c.put("action", "QUERY"), key), 115);
        assertEquals(started.toString(), snapshot(device, 115).toString());
    }

    @Test
    void queryNeverStartsAndAnExpiredCommandRemainsRejected() throws Exception {
        SimulatorSessions device = open();
        ObjectNode c = command().put("action", "QUERY");
        device.command(envelope(c, key), 5);
        assertEquals("UNKNOWN", snapshot(device, 6).at("/startReceipt/outcome").asText());
        device.command(envelope(c.put("action", "START"), key), 99);
        ObjectNode refused = snapshot(device, 100);
        assertEquals("REJECTED", refused.at("/startReceipt/outcome").asText());
        assertEquals("IDLE", refused.at("/guns/01").asText());
        device = open();
        device.command(envelope(c, key), 102);
        assertEquals(refused.toString(), snapshot(device, 102).toString());
    }

    @Test
    void faultPreservesEndEvidenceWhenTheDeviceReboots() throws Exception {
        SimulatorSessions device = open();
        ObjectNode c = command();
        device.command(envelope(c, key), 10);
        snapshot(device, 20);
        device = open("FAULT");
        ObjectNode end = snapshot(device, 50);
        assertEquals("FAULT", end.at("/guns/01").asText());
        assertEquals("ENDED", end.at("/startReceipt/outcome").asText());
        device = open();
        device.command(envelope(c.put("action", "QUERY"), key), 60);
        ObjectNode replay = snapshot(device, 61);
        assertEquals(end.get("startReceipt").toString(), replay.get("startReceipt").toString());
        assertEquals("IDLE", replay.at("/guns/01").asText());
    }

    @Test
    void metersSurviveRestartAndTheNextSessionStartsAtThePreviousEndReading() throws Exception {
        SimulatorSessions device = open();
        ObjectNode c = command();
        device.command(envelope(c, key), 10);
        snapshot(device, 20);
        ObjectNode first = device.meterSamples(10020).get(0);
        assertEquals(0.010, first.get("meterKwh").asDouble());
        assertEquals(c.get("sessionId"), first.get("sessionId"));
        device = open();
        assertEquals(first, device.meterSamples(10020).get(0));
        device = open("FAULT");
        JsonNode end = snapshot(device, 20020).get("startReceipt");
        assertEquals(0.020, end.get("meterKwh").asDouble());
        assertTrue(device.meterSamples(21020).isEmpty());
        device = open();
        ObjectNode next = command().put("expiresAt", 40000);
        device.command(envelope(next, key), 21000);
        JsonNode started = snapshot(device, 21020).get("startReceipt");
        assertEquals(0.020, started.get("meterKwh").asDouble());
        assertEquals(0.021, device.meterSamples(22020).get(0).get("meterKwh").asDouble());
    }
}
