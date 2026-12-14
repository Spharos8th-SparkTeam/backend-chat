package com.spark.backend_chat.common.media;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * frontend-user develop 채팅 업로드 계약:
 * objectKey = {@code {prefix}/{memberId}/{uuid}.{ext}} (기본 prefix {@code chat}).
 */
@Component
public class ChatObjectKeyPolicy {

    private static final Pattern FILE_NAME = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
                    + "\\.(png|jpg|jpeg|mp4|mov)$",
            Pattern.CASE_INSENSITIVE
    );

    private final String objectKeyPrefix;
    private final String publicBaseUrl;

    public ChatObjectKeyPolicy(
            @Value("${chat.media.object-key-prefix:chat}") String objectKeyPrefix,
            @Value("${chat.media.public-base-url:}") String publicBaseUrl
    ) {
        this.objectKeyPrefix = normalizePrefix(objectKeyPrefix);
        this.publicBaseUrl = normalizeBaseUrl(publicBaseUrl);
    }

    public String requireOwnedObjectKey(String rawKey, String senderMemberId) {
        if (rawKey == null || rawKey.isBlank() || senderMemberId == null || senderMemberId.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String objectKey = rawKey.trim();
        if (objectKey.startsWith("/") || objectKey.contains("..") || objectKey.contains("//")) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        String[] parts = objectKey.split("/");
        if (parts.length != 3) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        if (!objectKeyPrefix.equals(parts[0])) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        if (!senderMemberId.equalsIgnoreCase(parts[1])) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        if (!FILE_NAME.matcher(parts[2]).matches()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        return objectKey;
    }

    public String extensionOf(String objectKey) {
        int dot = objectKey.lastIndexOf('.');
        return objectKey.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public List<String> toMediaUrls(List<String> objectKeys) {
        if (publicBaseUrl.isEmpty() || objectKeys == null || objectKeys.isEmpty()) {
            return List.of();
        }
        List<String> urls = new ArrayList<>(objectKeys.size());
        for (String objectKey : objectKeys) {
            urls.add(publicBaseUrl + objectKey);
        }
        return urls;
    }

    public String objectKeyPrefix() {
        return objectKeyPrefix;
    }

    private static String normalizePrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            throw new IllegalArgumentException("chat.media.object-key-prefix must not be blank");
        }
        String normalized = prefix.trim();
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isEmpty() || normalized.contains("/")) {
            throw new IllegalArgumentException("chat.media.object-key-prefix must be a single path segment");
        }
        return normalized;
    }

    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return "";
        }
        String normalized = baseUrl.trim();
        if (!normalized.endsWith("/")) {
            normalized = normalized + "/";
        }
        return normalized;
    }
}
