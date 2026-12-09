package com.spark.backend_chat.message.service;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.common.media.ChatMediaProperties;
import com.spark.backend_chat.common.media.ChatMediaStorage;
import com.spark.backend_chat.message.dto.request.MediaUploadUrlRequest;
import com.spark.backend_chat.message.dto.response.MediaUploadUrlResponse;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChatMediaService {

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg");
    private static final Set<String> VIDEO_EXTENSIONS = Set.of("mp4", "mov");
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("png", "jpg", "jpeg", "mp4", "mov");
    private static final Map<String, String> CONTENT_TYPE_BY_EXTENSION = Map.of(
            "png", "image/png",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "mp4", "video/mp4",
            "mov", "video/quicktime"
    );

    private final ChatRoomRepository chatRoomRepository;
    private final ChatMediaStorage chatMediaStorage;
    private final ChatMediaProperties chatMediaProperties;

    public MediaUploadUrlResponse createUploadUrl(
            UUID chatRoomId,
            UUID memberId,
            MediaUploadUrlRequest request
    ) {
        ChatRoom room = chatRoomRepository.findByRoomUuid(chatRoomId.toString())
                .orElseThrow(() -> new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));
        if (!room.isActiveParticipant(memberId.toString())) {
            throw new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER);
        }
        if (!chatMediaStorage.isConfigured()) {
            throw new BusinessException(ErrorCode.MEDIA_STORAGE_NOT_CONFIGURED);
        }

        String extension = extensionOf(request.getFileName());
        String expectedContentType = CONTENT_TYPE_BY_EXTENSION.get(extension);
        String contentType = request.getContentType().trim().toLowerCase(Locale.ROOT);
        if (expectedContentType == null || !expectedContentType.equals(contentType)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        long fileSize = request.getFileSize();
        long maxBytes = maxBytesFor(extension);
        if (fileSize > maxBytes) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        String mediaKey = "chats/"
                + room.getRoomUuid()
                + "/"
                + memberId
                + "/"
                + UUID.randomUUID()
                + "."
                + extension;
        int expireSeconds = Math.max(60, chatMediaProperties.getUploadExpireSeconds());
        String uploadUrl = chatMediaStorage.createUploadUrl(
                mediaKey,
                contentType,
                fileSize,
                Duration.ofSeconds(expireSeconds)
        );

        return MediaUploadUrlResponse.builder()
                .uploadUrl(uploadUrl)
                .mediaKey(mediaKey)
                .contentType(contentType)
                .fileSize(fileSize)
                .expiresInSeconds(expireSeconds)
                .build();
    }

    private long maxBytesFor(String extension) {
        if (VIDEO_EXTENSIONS.contains(extension)) {
            return chatMediaProperties.getMaxVideoBytes();
        }
        if (IMAGE_EXTENSIONS.contains(extension)) {
            return chatMediaProperties.getMaxImageBytes();
        }
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    private String extensionOf(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String trimmed = fileName.trim();
        int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String baseName = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
        int dot = baseName.lastIndexOf('.');
        if (dot <= 0 || dot == baseName.length() - 1) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String extension = baseName.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        return extension;
    }
}
