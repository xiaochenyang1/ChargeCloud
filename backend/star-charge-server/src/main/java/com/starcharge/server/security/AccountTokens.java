package com.starcharge.server.security;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.JWTCreator;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

public class AccountTokens {
    public static final int LIFETIME_SECONDS = 3600;
    private static final String ISSUER = "star-charge-server";
    private final String audience;
    private final Algorithm algorithm;
    private final JWTVerifier verifier;

    AccountTokens(String encodedSecret, String audience) {
        this.audience = audience;
        byte[] key;
        if (encodedSecret.isEmpty()) {
            key = new byte[32];
            new SecureRandom().nextBytes(key);
        } else {
            key = Base64.getDecoder().decode(encodedSecret);
            if (key.length < 32) {
                throw new IllegalArgumentException("JWT signing secret requires at least 32 decoded bytes");
            }
        }
        algorithm = Algorithm.HMAC256(key);
        verifier = JWT.require(algorithm).withIssuer(ISSUER).withAudience(audience).build();
    }

    public String issue(long accountId) {
        return token(accountId).sign(algorithm);
    }

    protected String issueVersioned(long accountId, String claim, long version) {
        return token(accountId).withClaim(claim, version).sign(algorithm);
    }

    private JWTCreator.Builder token(long accountId) {
        Instant now = Instant.now();
        return JWT.create().withSubject(Long.toString(accountId)).withIssuer(ISSUER).withAudience(audience)
                .withIssuedAt(Date.from(now)).withExpiresAt(Date.from(now.plusSeconds(LIFETIME_SECONDS)));
    }

    public long verify(String token) {
        return accountId(verifiedToken(token));
    }

    protected DecodedJWT verifiedToken(String token) {
        DecodedJWT jwt = verifier.verify(token);
        if (jwt.getExpiresAt() == null || jwt.getSubject() == null) {
            throw new JWTVerificationException("Missing required claim");
        }
        return jwt;
    }

    protected long accountId(DecodedJWT jwt) {
        try {
            return Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException ex) {
            throw new JWTVerificationException("Invalid account ID");
        }
    }
}
