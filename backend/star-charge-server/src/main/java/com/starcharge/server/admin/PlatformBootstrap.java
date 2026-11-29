package com.starcharge.server.admin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PlatformBootstrap {
    @Bean
    ApplicationRunner initializePlatformAdmin(OperatorService operators,
            @Value("${PLATFORM_BOOTSTRAP_USERNAME:}") String username,
            @Value("${PLATFORM_BOOTSTRAP_PASSWORD:}") String password) {
        return args -> {
            if (!username.isEmpty() || !password.isEmpty()) {
                operators.bootstrap(username, password);
            }
        };
    }
}
