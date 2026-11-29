package com.starcharge.device;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class DeviceSimulator {
    static void run(Map<String, String> env) throws Exception {
        String code = env.getOrDefault("SIM_DEVICE_CODE", "");
        if (!code.matches("[A-Z0-9_-]{1,64}"))
            throw new IllegalArgumentException("请填写已登记的 SIM_DEVICE_CODE");
        byte[] key = Base64.getDecoder().decode(env.getOrDefault("SIM_DEVICE_KEY", ""));
        if (key.length != 32) throw new IllegalArgumentException("请配置后台签发的 SIM_DEVICE_KEY");
        String mode = env.getOrDefault("SIM_MODE", "continuous");
        if (!mode.matches("continuous|once|offline"))
            throw new IllegalArgumentException("SIM_MODE 支持 continuous、once、offline");
        int interval = Integer.parseInt(env.getOrDefault("SIM_INTERVAL_SECONDS", "10"));
        if (interval < 1 || interval > 3600)
            throw new IllegalArgumentException("心跳间隔应为 1 至 3600 秒");
        ObjectMapper json = new ObjectMapper();
        ObjectNode guns = json.createObjectNode();
        if (!"offline".equals(mode)) {
            for (String pair : env.getOrDefault("SIM_GUNS", "01=IDLE").split(",")) {
                if (!pair.matches("[A-Z0-9_-]{1,32}=(IDLE|FAULT|CHARGING|UNKNOWN)"))
                    throw new IllegalArgumentException("SIM_GUNS 示例：01=IDLE,02=FAULT");
                String[] parts = pair.split("=");
                guns.put(parts[0], parts[1]);
            }
        }
        MqttConnectOptions options =
                HeartbeatMqtt.options(
                        env.getOrDefault("MQTT_USERNAME", ""),
                        env.getOrDefault("MQTT_PASSWORD", ""),
                        true);
        MqttClient client =
                new MqttClient(
                        env.getOrDefault("MQTT_URL", "tcp://127.0.0.1:1883"),
                        "sim-" + UUID.randomUUID().toString().substring(0, 16),
                        new MemoryPersistence());
        client.setTimeToWait(6000);
        try {
            do {
                try {
                    if (!client.isConnected()) client.connect(options);
                    ObjectNode body =
                            json.createObjectNode()
                                    .put("reportedAt", System.currentTimeMillis())
                                    .put("online", !"offline".equals(mode));
                    body.set("guns", guns);
                    String report = json.writeValueAsString(body);
                    Mac mac = Mac.getInstance("HmacSHA256");
                    mac.init(new SecretKeySpec(key, "HmacSHA256"));
                    String signature =
                            Base64.getEncoder()
                                    .encodeToString(
                                            mac.doFinal(
                                                    (code + "\n" + report)
                                                            .getBytes(StandardCharsets.UTF_8)));
                    byte[] envelope =
                            json.writeValueAsBytes(
                                    json.createObjectNode()
                                            .put("report", report)
                                            .put("signature", signature));
                    client.publish(
                            HeartbeatMqtt.PREFIX + code + HeartbeatMqtt.SUFFIX, envelope, 1, false);
                    System.out.println("已向 MQTT 发布设备状态：" + code + " " + mode);
                } catch (MqttException e) {
                    if (!"continuous".equals(mode)) throw e;
                    System.err.println("MQTT 暂不可用，将重试。原因码 " + e.getReasonCode());
                }
                if (!"continuous".equals(mode)) break;
                Thread.sleep(interval * 1000L);
            } while (!Thread.currentThread().isInterrupted());
        } finally {
            if (client.isConnected()) client.disconnect();
            client.close();
        }
    }

    private DeviceSimulator() {}
}
