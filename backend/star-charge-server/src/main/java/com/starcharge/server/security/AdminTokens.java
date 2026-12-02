package com.starcharge.server.security;

import com.auth0.jwt.interfaces.DecodedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AdminTokens extends AccountTokens {
    private static final String AUTH_VERSION = "authVersion";

    public AdminTokens(@Value("${starcharge.admin-jwt-secret:}") String secret) {
        super(secret, "star-charge-admin");
    }

    public String issue(long accountId, long authVersion) {
        return issueVersioned(accountId, AUTH_VERSION, authVersion);
    }

    Session verifySession(String token) {
        DecodedJWT jwt = verifiedToken(token);
        Long version = jwt.getClaim(AUTH_VERSION).asLong();
        return new Session(accountId(jwt), version == null ? 0L : version);
    }

    static final class Session {
        final long adminId, authVersion;

        Session(long adminId, long authVersion) {
            this.adminId = adminId;
            this.authVersion = authVersion;
        }
    }
}
