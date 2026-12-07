package com.spark.backend_chat.common.auth;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginMemberTest {

	private static final UUID MEMBER_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");

	@AfterEach
	void clearRequest() {
		RequestContextHolder.resetRequestAttributes();
	}

	@Test
	void prodFailsWhenInternalSecretIsMissing() {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles("prod");

		assertThatThrownBy(() -> new LoginMember(environment))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void devFailsWhenInternalSecretIsMissing() {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles("dev");

		assertThatThrownBy(() -> new LoginMember(environment))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void acceptsRequestedUuidWhenItMatchesTheGatewayToken() {
		bind(token(MEMBER_ID));

		assertThat(new LoginMember(new MockEnvironment()).requireMatching(MEMBER_ID)).isEqualTo(MEMBER_ID);
	}

	@Test
	void rejectsRequestedUuidThatDiffersFromTheGatewayToken() {
		bind(token(MEMBER_ID));

		assertThatThrownBy(() -> new LoginMember(new MockEnvironment()).requireMatching(UUID.randomUUID()))
				.isInstanceOf(BusinessException.class)
				.extracting(exception -> ((BusinessException) exception).getErrorCode())
				.isEqualTo(ErrorCode.NOT_AUTHORIZED_OTHER);
	}

	private static void bind(String internalToken) {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.addHeader(LoginMember.INTERNAL_TOKEN_HEADER, internalToken);
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
	}

	private static String token(UUID memberId) {
		return Jwts.builder()
				.subject(memberId.toString())
				.expiration(Date.from(Instant.now().plus(1, ChronoUnit.MINUTES)))
				.signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(
						"ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=")))
				.compact();
	}
}
