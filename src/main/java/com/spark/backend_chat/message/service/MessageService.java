package com.spark.backend_chat.message.service;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.message.document.ChatMessage;
import com.spark.backend_chat.message.document.MessageMedia;
import com.spark.backend_chat.message.dto.request.MessageSendRequest;
import com.spark.backend_chat.message.dto.request.MessageTranslateRequest;
import com.spark.backend_chat.message.dto.request.SystemMessageCreateRequest;
import com.spark.backend_chat.message.dto.response.MessageResponse;
import com.spark.backend_chat.message.dto.response.MessageTranslateResponse;
import com.spark.backend_chat.message.enums.MediaFileType;
import com.spark.backend_chat.message.enums.MessageType;
import com.spark.backend_chat.message.enums.SenderRole;
import com.spark.backend_chat.message.enums.SystemCode;
import com.spark.backend_chat.message.enums.WarningCode;
import com.spark.backend_chat.message.support.ChatWarningDetector;
import com.spark.backend_chat.message.repository.MessageRepository;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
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
import java.util.Arrays;
import java.util.Date;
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
        String messagePreview = preview(body, media);
        ChatRoom beforeReserve = reserveSendSlot(room.getRoomUuid(), memberUuid, now);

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
        ChatMessage saved = null;
        boolean unreadUpdated = false;
        boolean previewUpdated = false;
        try {
            saved = messageRepository.save(message);
            unreadUpdated = incrementOtherUnread(room.getRoomUuid(), memberUuid);
            previewUpdated = updatePreviewIfNewer(room.getRoomUuid(), now, messagePreview);
        } catch (RuntimeException ex) {
            compensateFailedSend(
                    room.getRoomUuid(),
                    memberUuid,
                    saved,
                    unreadUpdated,
                    previewUpdated,
                    beforeReserve,
                    now
            );
            throw ex;
        }
        appendWarningIfNeeded(room.getRoomUuid(), memberUuid, body, now);
        log.info("메시지 전송. roomUuid={}, messageUuid={}", room.getRoomUuid(), saved.getMessageUuid());
        return toResponse(saved);
    }

    public MessageResponse createSystemMessage(
            UUID chatRoomId,
            UUID memberId,
            SystemMessageCreateRequest request
    ) {
        ChatRoom room = requireActiveRoom(chatRoomId, memberId);
        if (!isPurchaseSystemCode(request.getSystemCode())) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        String memberUuid = memberId.toString();
        Instant now = Instant.now();
        String body = systemBody(request.getSystemCode(), request.getContent());
        ChatMessage message = ChatMessage.builder()
                .messageUuid(UUID.randomUUID().toString())
                .roomUuid(room.getRoomUuid())
                .senderRole(SenderRole.SYSTEM)
                .messageType(MessageType.SYSTEM)
                .systemCode(request.getSystemCode())
                .purchaseUuid(request.getPurchaseId().toString())
                .body(body)
                .createdAt(now)
                .build();

        ChatMessage saved = messageRepository.save(message);
        try {
            incrementOtherUnread(room.getRoomUuid(), memberUuid);
            updatePreviewIfNewer(room.getRoomUuid(), now, preview(body, List.of()));
        } catch (RuntimeException ex) {
            messageRepository.delete(saved);
            throw ex;
        }
        log.info(
                "시스템 메시지 생성. roomUuid={}, systemCode={}, purchaseUuid={}",
                room.getRoomUuid(),
                request.getSystemCode(),
                request.getPurchaseId()
        );
        return toResponse(saved);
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

    private ChatRoom reserveSendSlot(String roomUuid, String senderUuid, Instant now) {
        Date sentAt = Date.from(now);
        Date windowStart = Date.from(now.minusSeconds(1));
        Document previous = mongoTemplate.getCollection(mongoTemplate.getCollectionName(ChatRoom.class))
                .findOneAndUpdate(
                        reserveQuery(roomUuid, senderUuid, sentAt, windowStart),
                        List.of(reserveUpdate(senderUuid, sentAt, windowStart, Date.from(now.plusSeconds(SEND_LOCK_SECONDS)))),
                        new FindOneAndUpdateOptions().returnDocument(ReturnDocument.BEFORE)
                );
        if (previous == null) {
            throw new BusinessException(ErrorCode.MESSAGE_SEND_LOCKED);
        }
        return mongoTemplate.getConverter().read(ChatRoom.class, previous);
    }

    private Document reserveQuery(String roomUuid, String senderUuid, Date sentAt, Date windowStart) {
        Document recentCount = new Document("$size", new Document("$filter", new Document()
                .append("input", new Document("$ifNull", List.of("$$sender.recent_send_at", List.of())))
                .append("as", "t")
                .append("cond", new Document("$gt", List.of("$$t", windowStart)))));
        return new Document("room_uuid", roomUuid)
                .append("$expr", new Document("$let", new Document()
                        .append("vars", new Document("sender", senderExpression(senderUuid)))
                        .append("in", new Document("$and", List.of(
                                new Document("$ne", Arrays.asList("$$sender", null)),
                                new Document("$lte", List.of(
                                        new Document("$ifNull", List.of("$$sender.send_locked_until", sentAt)),
                                        sentAt
                                )),
                                new Document("$lt", List.of(recentCount, SEND_BURST_LIMIT))
                        )))));
    }

    private Document reserveUpdate(String senderUuid, Date sentAt, Date windowStart, Date lockUntil) {
        Document recent = new Document("$filter", new Document()
                .append("input", new Document("$concatArrays", List.of(
                        new Document("$ifNull", List.of("$$p.recent_send_at", List.of())),
                        List.of(sentAt)
                )))
                .append("as", "t")
                .append("cond", new Document("$gt", List.of("$$t", windowStart))));
        Document updatedSender = new Document("$mergeObjects", List.of(
                "$$p",
                new Document("recent_send_at", "$$recent")
                        .append("send_locked_until", new Document("$cond", List.of(
                                new Document("$gte", List.of(new Document("$size", "$$recent"), SEND_BURST_LIMIT)),
                                lockUntil,
                                "$$p.send_locked_until"
                        )))
        ));
        return new Document("$set", new Document("participants", new Document("$map", new Document()
                .append("input", "$participants")
                .append("as", "p")
                .append("in", new Document("$cond", List.of(
                        new Document("$eq", List.of("$$p.member_uuid", senderUuid)),
                        new Document("$let", new Document()
                                .append("vars", new Document("recent", recent))
                                .append("in", updatedSender)),
                        "$$p"
                ))))));
    }

    private Document senderExpression(String senderUuid) {
        return new Document("$first", new Document("$filter", new Document()
                .append("input", "$participants")
                .append("as", "p")
                .append("cond", new Document("$eq", List.of("$$p.member_uuid", senderUuid)))));
    }

    private boolean incrementOtherUnread(String roomUuid, String senderUuid) {
        Update update = new Update()
                .inc("participants.$[other].unread_count", 1)
                .filterArray(Criteria.where("other.member_uuid").ne(senderUuid));
        var result = mongoTemplate.updateFirst(
                Query.query(Criteria.where("room_uuid").is(roomUuid)),
                update,
                ChatRoom.class
        );
        if (result.getMatchedCount() == 0) {
            throw new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND);
        }
        return true;
    }

    private boolean updatePreviewIfNewer(String roomUuid, Instant sentAt, String preview) {
        Query query = Query.query(new Criteria().andOperator(
                Criteria.where("room_uuid").is(roomUuid),
                new Criteria().orOperator(
                        Criteria.where("last_message_at").is(null),
                        Criteria.where("last_message_at").lt(sentAt)
                )
        ));
        Update update = new Update()
                .set("last_message_at", sentAt)
                .set("last_message_preview", preview)
                .set("updated_at", sentAt);
        return mongoTemplate.updateFirst(query, update, ChatRoom.class).getMatchedCount() > 0;
    }

    private void compensateFailedSend(
            String roomUuid,
            String senderUuid,
            ChatMessage saved,
            boolean unreadUpdated,
            boolean previewUpdated,
            ChatRoom beforeReserve,
            Instant sentAt
    ) {
        try {
            if (saved != null) {
                messageRepository.delete(saved);
            }
            if (unreadUpdated) {
                mongoTemplate.updateFirst(
                        Query.query(Criteria.where("room_uuid").is(roomUuid)),
                        new Update()
                                .inc("participants.$[other].unread_count", -1)
                                .filterArray(Criteria.where("other.member_uuid").ne(senderUuid)),
                        ChatRoom.class
                );
            }
            if (previewUpdated) {
                restorePreview(roomUuid, beforeReserve, sentAt);
            }
            restoreSendSlot(roomUuid, senderUuid, beforeReserve);
        } catch (RuntimeException ex) {
            log.error("메시지 전송 보상 실패. roomUuid={}", roomUuid, ex);
        }
    }

    private void restorePreview(String roomUuid, ChatRoom beforeReserve, Instant sentAt) {
        Query query = Query.query(Criteria.where("room_uuid").is(roomUuid).and("last_message_at").is(sentAt));
        Update update = new Update();
        if (beforeReserve.getLastMessageAt() == null) {
            update.unset("last_message_at");
        } else {
            update.set("last_message_at", beforeReserve.getLastMessageAt());
        }
        if (beforeReserve.getLastMessagePreview() == null) {
            update.unset("last_message_preview");
        } else {
            update.set("last_message_preview", beforeReserve.getLastMessagePreview());
        }
        update.set("updated_at", beforeReserve.getUpdatedAt());
        mongoTemplate.updateFirst(query, update, ChatRoom.class);
    }

    private void restoreSendSlot(String roomUuid, String senderUuid, ChatRoom beforeReserve) {
        ChatParticipant previous = beforeReserve.findParticipant(senderUuid)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER));
        Update update = new Update().filterArray(Criteria.where("self.member_uuid").is(senderUuid));
        if (previous.getRecentSendAt() == null || previous.getRecentSendAt().isEmpty()) {
            update.unset("participants.$[self].recent_send_at");
        } else {
            update.set("participants.$[self].recent_send_at", previous.getRecentSendAt());
        }
        if (previous.getSendLockedUntil() == null) {
            update.unset("participants.$[self].send_locked_until");
        } else {
            update.set("participants.$[self].send_locked_until", previous.getSendLockedUntil());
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
                    .fileSize(null)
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

    private void appendWarningIfNeeded(String roomUuid, String senderUuid, String body, Instant sentAt) {
        WarningCode warningCode = ChatWarningDetector.detect(body);
        if (warningCode == null) {
            return;
        }
        Instant warningAt = sentAt.plusMillis(1);
        String warningBody = warningBody(warningCode);
        ChatMessage warning = ChatMessage.builder()
                .messageUuid(UUID.randomUUID().toString())
                .roomUuid(roomUuid)
                .senderRole(SenderRole.SYSTEM)
                .messageType(MessageType.SYSTEM)
                .systemCode(warningSystemCode(warningCode))
                .warningCode(warningCode)
                .body(warningBody)
                .createdAt(warningAt)
                .build();
        try {
            messageRepository.save(warning);
            incrementOtherUnread(roomUuid, senderUuid);
            updatePreviewIfNewer(roomUuid, warningAt, warningBody);
        } catch (RuntimeException ex) {
            log.error("경고 메시지 저장 실패. roomUuid={}, warningCode={}", roomUuid, warningCode, ex);
        }
    }

    private boolean isPurchaseSystemCode(SystemCode systemCode) {
        return systemCode == SystemCode.PURCHASE_REQUEST
                || systemCode == SystemCode.PAYMENT_REQUEST
                || systemCode == SystemCode.PURCHASE_REJECTED;
    }

    private String systemBody(SystemCode systemCode, String content) {
        if (content != null && !content.isBlank()) {
            return content.trim();
        }
        return switch (systemCode) {
            case PURCHASE_REQUEST -> "구매를 신청합니다. 수락해 주세요.";
            case PAYMENT_REQUEST -> "판매자가 구매를 승인했어요. 결제를 진행해 주세요.";
            case PURCHASE_REJECTED -> "판매자가 구매 신청을 거절했습니다. 상품은 판매중으로 유지됩니다.";
            default -> throw new BusinessException(ErrorCode.INVALID_REQUEST);
        };
    }

    private SystemCode warningSystemCode(WarningCode warningCode) {
        if (warningCode == WarningCode.PERSONAL_INFO) {
            return SystemCode.PERSONAL_INFO_WARNING;
        }
        return SystemCode.EXTERNAL_PAYMENT_WARNING;
    }

    private String warningBody(WarningCode warningCode) {
        if (warningCode == WarningCode.PERSONAL_INFO) {
            return "개인정보 전송이 감지되었습니다. 개인정보 공유에 유의해 주세요.";
        }
        return "외부 결제가 감지되었습니다. 플랫폼 내 결제를 이용해 주세요.";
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
                .systemCode(message.getSystemCode())
                .warningCode(message.getWarningCode())
                .purchaseId(message.getPurchaseUuid() == null ? null : UUID.fromString(message.getPurchaseUuid()))
                .createdAt(LocalDateTime.ofInstant(message.getCreatedAt(), ZoneOffset.UTC))
                .build();
    }
}
