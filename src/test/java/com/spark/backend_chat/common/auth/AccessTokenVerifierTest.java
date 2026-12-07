package com.spark.backend_chat.common.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessTokenVerifierTest {

    @Test
    void devRequiresIssuerAndAudience() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        environment.setProperty("JWT_SECRET_BASE64", "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");

        assertThatThrownBy(() -> new AccessTokenVerifier(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("JWT_ISSUER and JWT_AUDIENCE are required");
    }

    @Test
    void prodRequiresIssuerAndAudience() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        environment.setProperty("JWT_SECRET_BASE64", "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
        environment.setProperty("JWT_ISSUER", "respark");

        assertThatThrownBy(() -> new AccessTokenVerifier(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("JWT_ISSUER and JWT_AUDIENCE are required");
    }

    @Test
    void localStartsWithoutIssuerOrAudience() {
        new AccessTokenVerifier(new MockEnvironment());
    }
}
