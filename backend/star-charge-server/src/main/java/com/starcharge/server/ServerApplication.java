package com.starcharge.server;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

@org.springframework.scheduling.annotation.EnableScheduling
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class ServerApplication {
    @Bean
    Clock stationClock() { return Clock.system(ZoneId.of("Asia/Shanghai")); }

    public static void main(String[] args) {
        SpringApplication.run(ServerApplication.class, args);
    }
}
