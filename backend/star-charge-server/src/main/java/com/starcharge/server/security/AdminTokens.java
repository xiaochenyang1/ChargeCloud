package com.starcharge.server.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AdminTokens extends AccountTokens {
    public AdminTokens(@Value("${starcharge.admin-jwt-secret:}") String secret) {
        super(secret, "star-charge-admin");
    }
}
