package com.starcharge.device;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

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
        boolean continuous = "continuous".equals(mode);
        Path directory =
                Paths.get(
                        env.getOrDefault(
                                "SIM_STATE_DIR",
                                Paths.get(
                                                System.getProperty("user.home"),
                                                ".chargecloud",
                                                "simulator")
                                        .toString()));
        if (continuous) Files.createDirectories(directory);
        try (FileChannel channel =
                        continuous
                                ? FileChannel.open(
                                        directory.resolve(code + ".lock"),
                                        StandardOpenOption.CREATE,
                                        StandardOpenOption.WRITE)
                                : null;
                FileLock lock = continuous ? channel.tryLock() : null) {
            if (continuous && lock == null) throw new IllegalStateException("该设备模拟器正在运行");
            long delay = Long.parseLong(env.getOrDefault("SIM_START_DELAY_MS", "1500"));
            long stopDelay = Long.parseLong(env.getOrDefault("SIM_STOP_DELAY_MS", "1500"));
            if (stopDelay < 0 || stopDelay > 3600000 || delay < 0 || delay > 3600000)
                throw new IllegalArgumentException("启停延时须在 0 至 3600000 毫秒之间");
            SimulatorSessions sessions =
                    continuous
                            ? new SimulatorSessions(
                                    json,
                                    directory.resolve(code + ".json"),
                                    code,
                                    key,
                                    guns,
                                    delay,
                                    stopDelay)
                            : null;
            boolean subscribed = false;
            do {
                try {
                    if (!client.isConnected()) {
                        subscribed = false;
                        client.connect(options);
                    }
                    if (continuous && !subscribed) {
                        client.subscribe(
                                HeartbeatMqtt.PREFIX + code + "/commands",
                                1,
                                (topic, msg) -> {
                                    if (!msg.isRetained())
                                        sessions.command(
                                                msg.getPayload(), System.currentTimeMillis());
                                });
                        subscribed = true;
                    }
                    ObjectNode body =
                            json.createObjectNode()
                                    .put("reportedAt", System.currentTimeMillis())
                                    .put("online", !"offline".equals(mode));
                    if (continuous) sessions.snapshot(body, body.get("reportedAt").asLong());
                    else body.set("guns", guns);
                    publish(client, json, code, key, HeartbeatMqtt.SUFFIX, "", body);
                    if (continuous)
                        for (ObjectNode sample :
                                sessions.meterSamples(body.get("reportedAt").asLong()))
                            publish(client, json, code, key, "/meter", "meter\n", sample);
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

    private static void publish(
            MqttClient client,
            ObjectMapper json,
            String code,
            byte[] key,
            String suffix,
            String domain,
            ObjectNode body)
            throws Exception {
        String report = json.writeValueAsString(body);
        String signature =
                Base64.getEncoder()
                        .encodeToString(SimulatorSessions.sign(key, domain + code + "\n" + report));
        client.publish(
                HeartbeatMqtt.PREFIX + code + suffix,
                json.writeValueAsBytes(
                        json.createObjectNode().put("report", report).put("signature", signature)),
                1,
                false);
    }

    private DeviceSimulator() {}
}
