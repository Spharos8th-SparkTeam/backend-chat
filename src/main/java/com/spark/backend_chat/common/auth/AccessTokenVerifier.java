package com.spark.backend_chat.common.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

@Component
public class AccessTokenVerifier {

    private static final String LOCAL_ACCESS_SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    private final SecretKey accessKey;
    private final String issuer;
    private final String audience;

    public AccessTokenVerifier(Environment environment) {
        boolean deployed = requiresDeployedSecret(environment.getActiveProfiles());
        String secret = environment.getProperty("JWT_SECRET_BASE64");
        if (secret == null || secret.isBlank()) {
            if (deployed) {
                throw new IllegalStateException("JWT_SECRET_BASE64 is required");
            }
            secret = LOCAL_ACCESS_SECRET;
        }
        byte[] decoded = Base64.getDecoder().decode(secret.trim());
        if (decoded.length < 32) {
            throw new IllegalStateException("JWT_SECRET_BASE64는 32바이트 이상이어야 합니다.");
        }
        this.accessKey = Keys.hmacShaKeyFor(decoded);
        this.issuer = blankToNull(environment.getProperty("JWT_ISSUER"));
        this.audience = blankToNull(environment.getProperty("JWT_AUDIENCE"));
        if (deployed && (this.issuer == null || this.audience == null)) {
            throw new IllegalStateException("JWT_ISSUER and JWT_AUDIENCE are required");
        }
    }

    public UUID verify(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(accessKey).build().parseSignedClaims(token).getPayload();
            if (claims.getExpiration() == null) {
                throw new InvalidAccessTokenException();
            }
            if (issuer != null && !issuer.equals(claims.getIssuer())) {
                throw new InvalidAccessTokenException();
            }
            if (audience != null && (claims.getAudience() == null || !claims.getAudience().contains(audience))) {
                throw new InvalidAccessTokenException();
            }
            return UUID.fromString(claims.getSubject());
        } catch (JwtException | IllegalArgumentException exception) {
            throw new InvalidAccessTokenException();
        }
    }

    private static boolean requiresDeployedSecret(String[] profiles) {
        return Arrays.stream(profiles).anyMatch(profile -> "prod".equals(profile) || "dev".equals(profile));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public static class InvalidAccessTokenException extends RuntimeException {
    }
}
