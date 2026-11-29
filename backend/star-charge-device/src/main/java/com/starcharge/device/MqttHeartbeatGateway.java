package com.starcharge.device;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.annotation.PreDestroy;

@Component
@ConditionalOnProperty(name = "MQTT_URL")
class MqttHeartbeatGateway implements MqttCallback {
    private static final Logger LOG = LoggerFactory.getLogger(MqttHeartbeatGateway.class);
    private static final Pattern TOPIC =
            Pattern.compile(HeartbeatMqtt.PREFIX + "([A-Z0-9_-]{1,64})/(heartbeat|meter)");
    private final MqttAsyncClient client;
    private final MqttConnectOptions options;
    private final RestTemplate http;
    private final String server;
    private final ObjectMapper json;
    private volatile boolean subscribed;

    MqttHeartbeatGateway(
            @Value("${MQTT_URL}") String broker,
            @Value("${MQTT_CLIENT_ID:starcharge-gateway}") String id,
            @Value("${MQTT_USERNAME:}") String user,
            @Value("${MQTT_PASSWORD:}") String password,
            @Value("${DEVICE_SERVER_URL:http://127.0.0.1:8080}") String server,
            ObjectMapper json,
            RestTemplateBuilder builder)
            throws MqttException {
        this.server = server;
        this.json = json;
        http =
                builder.setConnectTimeout(Duration.ofSeconds(3))
                        .setReadTimeout(Duration.ofSeconds(5))
                        .build();
        options = HeartbeatMqtt.options(user, password, false);
        client = new MqttAsyncClient(broker, id, new MemoryPersistence());
        client.setCallback(this);
    }

    @Scheduled(fixedDelay = 3000)
    public synchronized void connect() {
        try {
            if (!client.isConnected()) {
                subscribed = false;
                client.connect(options).waitForCompletion(6000);
            }
            if (!subscribed) {
                client.subscribe(
                                new String[] {
                                    HeartbeatMqtt.PREFIX + "+/heartbeat",
                                    HeartbeatMqtt.PREFIX + "+/meter"
                                },
                                new int[] {1, 1})
                        .waitForCompletion(6000);
                subscribed = true;
                LOG.info("已订阅设备心跳及计量采样");
            }
        } catch (MqttException e) {
            LOG.warn("MQTT 连接或订阅失败，原因码 {}", e.getReasonCode());
        }
    }

    public void connectionLost(Throwable cause) {
        subscribed = false;
    }

    public void deliveryComplete(IMqttDeliveryToken token) {}

    public void messageArrived(String topic, MqttMessage message) throws Exception {
        Matcher match = TOPIC.matcher(topic);
        if (!match.matches() || message.isRetained() || message.getPayload().length > 65536) return;
        JsonNode envelope;
        try {
            envelope = json.readTree(new String(message.getPayload(), StandardCharsets.UTF_8));
        } catch (JsonProcessingException ignored) {
            return;
        }
        if (envelope == null
                || !envelope.path("report").isTextual()
                || !envelope.path("signature").isTextual()) return;
        String signature = envelope.get("signature").asText();
        if (!signature.matches("[A-Za-z0-9+/]{43}=")) return;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Device-Signature", signature);
        HttpEntity<byte[]> request =
                new HttpEntity<>(
                        envelope.get("report").asText().getBytes(StandardCharsets.UTF_8), headers);
        try {
            JsonNode response =
                    http.postForObject(
                            server + "/api/v1/device-events/{code}/{kind}",
                            request,
                            JsonNode.class,
                            match.group(1),
                            match.group(2));
            if (!"heartbeat".equals(match.group(2))) return;
            JsonNode command = response == null ? null : response.at("/data/command");
            // Returning from the inbound callback lets Paho process queued QoS 1 acknowledgements.
            if (command != null
                    && command.path("payload").isTextual()
                    && command.path("signature").isTextual())
                publishCommand(match.group(1), command);
        } catch (HttpClientErrorException e) {
            if (e.getRawStatusCode() == 429) throw e;
            LOG.warn(
                    "设备 {} 上报 {} 被拒绝，HTTP {}",
                    match.group(1),
                    match.group(2),
                    e.getRawStatusCode());
        }
        // A transient delivery failure escapes the callback. QoS 1 can redeliver after reconnect.
    }

    private void publishCommand(String code, JsonNode command)
            throws MqttException, JsonProcessingException {
        try {
            client.publish(
                    HeartbeatMqtt.PREFIX + code + "/commands",
                    json.writeValueAsBytes(command),
                    1,
                    false);
        } catch (MqttException e) {
            // Unacknowledged commands remain in MySQL and are offered again on subsequent
            // heartbeats.
            if (e.getReasonCode() != MqttException.REASON_CODE_MAX_INFLIGHT) throw e;
            LOG.debug("设备 {} 的下行队列已满，等待后续心跳", code);
        }
    }

    @PreDestroy
    synchronized void close() throws MqttException {
        if (client.isConnected()) client.disconnect().waitForCompletion(6000);
        client.close();
    }
}
