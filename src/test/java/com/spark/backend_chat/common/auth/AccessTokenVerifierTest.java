package com.spark.backend_chat.common.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessTokenVerifierTest {

    private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    @Test
    void missingKeyFailsWithoutProfile() {
        assertThatThrownBy(() -> new AccessTokenVerifier(new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("JWT_SECRET_BASE64 is required");
    }

    @Test
    void missingKeyFailsOnAnotherProfile() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("staging");

        assertThatThrownBy(() -> new AccessTokenVerifier(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("JWT_SECRET_BASE64 is required");
    }

    @Test
    void devRequiresIssuerAndAudience() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        environment.setProperty("JWT_SECRET_BASE64", SECRET);

        assertThatThrownBy(() -> new AccessTokenVerifier(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("JWT_ISSUER and JWT_AUDIENCE are required");
    }

    @Test
    void prodRequiresIssuerAndAudience() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        environment.setProperty("JWT_SECRET_BASE64", SECRET);
        environment.setProperty("JWT_ISSUER", "respark");

        assertThatThrownBy(() -> new AccessTokenVerifier(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("JWT_ISSUER and JWT_AUDIENCE are required");
    }

    @Test
    void startsWithoutIssuerWhenKeyIsSet() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("JWT_SECRET_BASE64", SECRET);

        new AccessTokenVerifier(environment);
    }
}
