package com.spark.backend_chat.message.service;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.message.document.ChatMessage;
import com.spark.backend_chat.message.document.MessageMedia;
import com.spark.backend_chat.message.dto.request.MessageSendRequest;
import com.spark.backend_chat.message.dto.request.MessageTranslateRequest;
import com.spark.backend_chat.message.dto.response.MessageResponse;
import com.spark.backend_chat.message.dto.response.MessageTranslateResponse;
import com.spark.backend_chat.message.enums.MediaFileType;
import com.spark.backend_chat.message.enums.MessageType;
import com.spark.backend_chat.message.enums.SenderRole;
import com.spark.backend_chat.message.repository.MessageRepository;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class MessageService {

    private static final int SEND_BURST_LIMIT = 5;
    private static final int SEND_LOCK_SECONDS = 10;
    private static final int PREVIEW_MAX_LENGTH = 100;
    // 전송 API는 object key만 받는다. messages validator는 file_size 1 이상을 요구한다.
    private static final long UNKNOWN_FILE_SIZE = 1L;

    private final ChatRoomRepository chatRoomRepository;
    private final MessageRepository messageRepository;
    private final MongoTemplate mongoTemplate;

    public List<MessageResponse> getMessages(UUID chatRoomId, UUID memberId) {
        ChatRoom room = requireActiveRoom(chatRoomId, memberId);

        return messageRepository.findByRoomUuidOrderByCreatedAtAsc(room.getRoomUuid()).stream()
                .map(this::toResponse)
                .toList();
    }

    public MessageResponse sendMessage(UUID chatRoomId, UUID memberId, MessageSendRequest request) {
        ChatRoom room = requireActiveRoom(chatRoomId, memberId);
        String memberUuid = memberId.toString();
        ChatParticipant sender = room.findParticipant(memberUuid)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER));

        String body = normalizeBody(request.getContent());
        List<MessageMedia> media = toMedia(request.getMediaKeys());
        if (body == null && media.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        Instant now = Instant.now();
        assertSendAllowed(room.getRoomUuid(), memberUuid, sender, now);

        ChatMessage message = ChatMessage.builder()
                .messageUuid(UUID.randomUUID().toString())
                .roomUuid(room.getRoomUuid())
                .senderUuid(memberUuid)
                .senderRole(SenderRole.valueOf(sender.getRole().name()))
                .messageType(resolveMessageType(media))
                .body(body)
                .media(media)
                .createdAt(now)
                .build();
        messageRepository.save(message);

        long sentInLastSecond = messageRepository.countByRoomUuidAndSenderUuidAndCreatedAtGreaterThanEqual(
                room.getRoomUuid(),
                memberUuid,
                now.minusSeconds(1)
        );
        updateRoomAfterSend(room.getRoomUuid(), memberUuid, now, preview(body, media), sentInLastSecond >= SEND_BURST_LIMIT);
        log.info("메시지 전송. roomUuid={}, messageUuid={}", room.getRoomUuid(), message.getMessageUuid());
        return toResponse(message);
    }

    public MessageTranslateResponse translateMessage(
            UUID messageId,
            UUID memberId,
            MessageTranslateRequest request
    ) {
        throw new BusinessException(ErrorCode.FEATURE_NOT_READY);
    }

    private ChatRoom requireActiveRoom(UUID chatRoomId, UUID memberId) {
        ChatRoom room = chatRoomRepository.findByRoomUuid(chatRoomId.toString())
                .orElseThrow(() -> new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));
        if (!room.isActiveParticipant(memberId.toString())) {
            throw new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER);
        }
        return room;
    }

    private void assertSendAllowed(String roomUuid, String memberUuid, ChatParticipant sender, Instant now) {
        if (sender.getSendLockedUntil() != null && sender.getSendLockedUntil().isAfter(now)) {
            throw new BusinessException(ErrorCode.MESSAGE_SEND_LOCKED);
        }
        long recent = messageRepository.countByRoomUuidAndSenderUuidAndCreatedAtGreaterThanEqual(
                roomUuid,
                memberUuid,
                now.minusSeconds(1)
        );
        if (recent >= SEND_BURST_LIMIT) {
            throw new BusinessException(ErrorCode.MESSAGE_SEND_LOCKED);
        }
    }

    private void updateRoomAfterSend(
            String roomUuid,
            String senderUuid,
            Instant sentAt,
            String preview,
            boolean lockSender
    ) {
        Update update = new Update()
                .set("last_message_at", sentAt)
                .set("last_message_preview", preview)
                .set("updated_at", sentAt)
                .inc("participants.$[other].unread_count", 1)
                .filterArray(Criteria.where("other.member_uuid").ne(senderUuid));
        if (lockSender) {
            update.set("participants.$[self].send_locked_until", sentAt.plusSeconds(SEND_LOCK_SECONDS))
                    .filterArray(Criteria.where("self.member_uuid").is(senderUuid));
        }
        mongoTemplate.updateFirst(Query.query(Criteria.where("room_uuid").is(roomUuid)), update, ChatRoom.class);
    }

    private String normalizeBody(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        return content.trim();
    }

    private List<MessageMedia> toMedia(List<String> mediaKeys) {
        if (mediaKeys == null || mediaKeys.isEmpty()) {
            return List.of();
        }
        List<MessageMedia> media = new ArrayList<>();
        Instant purgeAt = Instant.now().plus(90, ChronoUnit.DAYS);
        int sortOrder = 0;
        for (String mediaKey : mediaKeys) {
            if (mediaKey == null || mediaKey.isBlank()) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
            String extension = extensionOf(mediaKey.trim());
            media.add(MessageMedia.builder()
                    .objectKey(mediaKey.trim())
                    .fileType(fileTypeOf(extension))
                    .fileExt(extension)
                    .fileSize(UNKNOWN_FILE_SIZE)
                    .sortOrder(sortOrder)
                    .purgeAt(purgeAt)
                    .build());
            sortOrder++;
        }
        return media;
    }

    private String extensionOf(String objectKey) {
        int dot = objectKey.lastIndexOf('.');
        if (dot < 0 || dot == objectKey.length() - 1) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String extension = objectKey.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!extension.equals("png") && !extension.equals("jpg") && !extension.equals("jpeg")
                && !extension.equals("mp4") && !extension.equals("mov")) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        return extension;
    }

    private MediaFileType fileTypeOf(String extension) {
        if (extension.equals("mp4") || extension.equals("mov")) {
            return MediaFileType.VIDEO;
        }
        return MediaFileType.IMAGE;
    }

    private MessageType resolveMessageType(List<MessageMedia> media) {
        if (media.isEmpty()) {
            return MessageType.TEXT;
        }
        boolean video = media.stream().anyMatch((item) -> item.getFileType() == MediaFileType.VIDEO);
        return video ? MessageType.VIDEO : MessageType.IMAGE;
    }

    private String preview(String body, List<MessageMedia> media) {
        if (body != null) {
            return body.length() <= PREVIEW_MAX_LENGTH ? body : body.substring(0, PREVIEW_MAX_LENGTH);
        }
        boolean video = media.stream().anyMatch((item) -> item.getFileType() == MediaFileType.VIDEO);
        return video ? "동영상" : "사진";
    }

    private MessageResponse toResponse(ChatMessage message) {
        List<String> mediaKeys = message.getMedia() == null
                ? List.of()
                : message.getMedia().stream().map(MessageMedia::getObjectKey).toList();
        return MessageResponse.builder()
                .messageId(UUID.fromString(message.getMessageUuid()))
                .chatRoomId(UUID.fromString(message.getRoomUuid()))
                .senderId(message.getSenderUuid() == null ? null : UUID.fromString(message.getSenderUuid()))
                .content(message.getBody())
                .mediaKeys(mediaKeys)
                .createdAt(LocalDateTime.ofInstant(message.getCreatedAt(), ZoneOffset.UTC))
                .build();
    }
}
