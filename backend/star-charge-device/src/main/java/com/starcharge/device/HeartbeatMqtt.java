package com.starcharge.device;

import org.eclipse.paho.client.mqttv3.MqttConnectOptions;

final class HeartbeatMqtt {
    static final String PREFIX = "starcharge/devices/";
    static final String SUFFIX = "/heartbeat";

    static MqttConnectOptions options(String user, String password, boolean cleanSession) {
        MqttConnectOptions options = new MqttConnectOptions();
        options.setMqttVersion(MqttConnectOptions.MQTT_VERSION_3_1_1);
        options.setCleanSession(cleanSession);
        options.setConnectionTimeout(4);
        options.setKeepAliveInterval(20);
        options.setHttpsHostnameVerificationEnabled(true);
        if (!user.isEmpty()) options.setUserName(user);
        if (!password.isEmpty()) options.setPassword(password.toCharArray());
        return options;
    }

    private HeartbeatMqtt() {}
}
