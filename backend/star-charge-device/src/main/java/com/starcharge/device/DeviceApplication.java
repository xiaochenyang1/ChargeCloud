package com.starcharge.device;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@org.springframework.scheduling.annotation.EnableScheduling
@SpringBootApplication
public class DeviceApplication {
    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "simulate".equals(args[0])) {
            DeviceSimulator.run(System.getenv());
            return;
        }
        SpringApplication.run(DeviceApplication.class, args);
    }
}
