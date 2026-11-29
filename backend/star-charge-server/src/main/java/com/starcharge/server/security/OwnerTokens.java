package com.starcharge.server.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class OwnerTokens extends AccountTokens {
    public OwnerTokens(@Value("${OWNER_JWT_SECRET:}") String secret) {
        super(secret, "star-charge-owner");
    }
}
