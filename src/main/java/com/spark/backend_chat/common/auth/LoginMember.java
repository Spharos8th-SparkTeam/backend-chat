package com.spark.backend_chat.common.auth;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.crypto.SecretKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

@Component
public class LoginMember {

	public static final String MEMBER_UUID_HEADER = "X-Member-UUID";
	public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
	private static final String LOCAL_INTERNAL_SECRET = "ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=";

	private final SecretKey internalKey;

	public LoginMember(Environment environment) {
		String secret = environment.getProperty("GATEWAY_INTERNAL_TOKEN_SECRET");
		if (secret == null || secret.isBlank()) {
			if (requiresDeployedSecret(environment.getActiveProfiles())) {
				throw new IllegalStateException("GATEWAY_INTERNAL_TOKEN_SECRET is required");
			}
			secret = LOCAL_INTERNAL_SECRET;
		}
		this.internalKey = Keys.hmacShaKeyFor(Base64.getDecoder().decode(secret.trim()));
	}

	private static boolean requiresDeployedSecret(String[] profiles) {
		return Arrays.stream(profiles).anyMatch(profile -> "prod".equals(profile) || "dev".equals(profile));
	}

	public UUID requireMatching(UUID requestedMemberId) {
		if (requestedMemberId == null) {
			throw new BusinessException(ErrorCode.MISSING_MEMBER_UUID);
		}
		if (!requestedMemberId.equals(loggedInMemberId())) {
			throw new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER);
		}
		return requestedMemberId;
	}

	private UUID loggedInMemberId() {
		ServletRequestAttributes attributes =
				(ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
		if (attributes == null) {
			throw new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER);
		}
		String token = attributes.getRequest().getHeader(INTERNAL_TOKEN_HEADER);
		if (token == null || token.isBlank()) {
			throw new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER);
		}
		try {
			String subject = Jwts.parser()
					.verifyWith(internalKey)
					.build()
					.parseSignedClaims(token)
					.getPayload()
					.getSubject();
			return UUID.fromString(subject);
		} catch (RuntimeException exception) {
			throw new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER);
		}
	}
}
