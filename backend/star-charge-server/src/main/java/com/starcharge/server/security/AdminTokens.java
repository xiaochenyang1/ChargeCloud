package com.starcharge.server.security;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AdminTokens {
    public static final int LIFETIME_SECONDS = 3600;
    private static final String ISSUER = "star-charge-server";
    private static final String AUDIENCE = "star-charge-admin";
    private final Algorithm algorithm;
    private final JWTVerifier verifier;

    public AdminTokens(@Value("${starcharge.admin-jwt-secret:}") String encodedSecret) {
        byte[] key;
        if (encodedSecret.isEmpty()) {
            key = new byte[32];
            new SecureRandom().nextBytes(key);
        } else {
            key = Base64.getDecoder().decode(encodedSecret);
            if (key.length < 32) {
                throw new IllegalArgumentException("ADMIN_JWT_SECRET requires at least 32 decoded bytes");
            }
        }
        algorithm = Algorithm.HMAC256(key);
        verifier = JWT.require(algorithm).withIssuer(ISSUER).withAudience(AUDIENCE).build();
    }

    public String issue(long adminId) {
        Instant now = Instant.now();
        return JWT.create().withSubject(Long.toString(adminId)).withIssuer(ISSUER).withAudience(AUDIENCE)
                .withIssuedAt(Date.from(now)).withExpiresAt(Date.from(now.plusSeconds(LIFETIME_SECONDS)))
                .sign(algorithm);
    }

    public long verify(String token) {
        DecodedJWT jwt = verifier.verify(token);
        if (jwt.getExpiresAt() == null || jwt.getSubject() == null) {
            throw new JWTVerificationException("Missing required claim");
        }
        try {
            return Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException ex) {
            throw new JWTVerificationException("Invalid account ID");
        }
    }
}
