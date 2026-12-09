package com.spark.backend_chat.message.service;

import com.spark.backend_chat.common.client.TranslationClient;
import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.message.document.ChatMessage;
import com.spark.backend_chat.message.document.MessageMedia;
import com.spark.backend_chat.message.document.MessageTranslation;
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
import com.spark.backend_chat.message.websocket.ChatMessageBroadcaster;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class MessageService {

    private static final int SEND_BURST_LIMIT = 5;
    private static final int SEND_LOCK_SECONDS = 10;
    private static final int TRANSLATE_BURST_LIMIT = 5;
    private static final int TRANSLATE_LOCK_SECONDS = 10;
    private static final int PREVIEW_MAX_LENGTH = 100;
    private static final String TRANSLATION_PROVIDER = "google";

    // 테스트에서 방 갱신 실패 후 카드와 안 읽은 수가 같이 되돌아가는지 확인할 때 사용
    private volatile boolean failRoomEffect;

    private final ChatRoomRepository chatRoomRepository;
    private final MessageRepository messageRepository;
    private final MongoTemplate mongoTemplate;
    private final ChatMessageBroadcaster chatMessageBroadcaster;
    private final TranslationClient translationClient;
    private final ConcurrentHashMap<String, CompletableFuture<String>> inFlightTranslations = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TranslateRateWindow> translateRateWindows = new ConcurrentHashMap<>();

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
        List<MessageMedia> media = toMedia(request.getMediaKeys(), room.getRoomUuid(), memberUuid);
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
            previewUpdated = recordMessageOnRoom(room.getRoomUuid(), memberUuid, now, messagePreview);
            unreadUpdated = true;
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
        MessageResponse warning = appendWarningOrCompensate(
                room.getRoomUuid(),
                memberUuid,
                body,
                now,
                saved,
                beforeReserve
        );
        log.info("메시지 전송. roomUuid={}, messageUuid={}", room.getRoomUuid(), saved.getMessageUuid());
        MessageResponse response = toResponse(saved);
        publishQuietly(response);
        if (warning != null) {
            publishQuietly(warning);
        }
        return response;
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
        ChatMessage existing = messageRepository.findByPurchaseUuid(request.getPurchaseId().toString()).stream()
                .filter(message -> message.getSystemCode() == request.getSystemCode()
                        && room.getRoomUuid().equals(message.getRoomUuid()))
                .findFirst()
                .orElse(null);
        if (existing != null) {
            return toResponse(existing);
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
            recordMessageOnRoom(room.getRoomUuid(), memberUuid, now, preview(body, List.of()));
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
        MessageResponse response = toResponse(saved);
        publishQuietly(response);
        return response;
    }

    public MessageTranslateResponse translateMessage(
            UUID messageId,
            UUID memberId,
            MessageTranslateRequest request
    ) {
        String targetLanguage = normalizeTargetLanguage(request.getTargetLanguage());
        ChatMessage message = messageRepository.findByMessageUuid(messageId.toString())
                .orElseThrow(() -> new BusinessException(ErrorCode.MESSAGE_NOT_FOUND));
        requireActiveRoom(UUID.fromString(message.getRoomUuid()), memberId);

        String body = normalizeBody(message.getBody());
        if (body == null) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        MessageTranslation cached = findCachedTranslation(message, targetLanguage);
        if (cached != null) {
            return toTranslateResponse(messageId, targetLanguage, cached.getText());
        }

        String translated = translateWithSharedFlight(message, body, targetLanguage, memberId);
        return toTranslateResponse(messageId, targetLanguage, translated);
    }

    private String translateWithSharedFlight(
            ChatMessage message,
            String body,
            String targetLanguage,
            UUID memberId
    ) {
        String flightKey = message.getMessageUuid() + "|" + targetLanguage;
        CompletableFuture<String> created = new CompletableFuture<>();
        CompletableFuture<String> existing = inFlightTranslations.putIfAbsent(flightKey, created);
        if (existing != null) {
            return awaitTranslation(existing);
        }
        try {
            reserveTranslateSlot(memberId);
            // 대기 중에 다른 요청이 캐시를 채웠을 수 있다
            ChatMessage latest = messageRepository.findByMessageUuid(message.getMessageUuid())
                    .orElseThrow(() -> new BusinessException(ErrorCode.MESSAGE_NOT_FOUND));
            MessageTranslation cached = findCachedTranslation(latest, targetLanguage);
            if (cached != null) {
                created.complete(cached.getText());
                return cached.getText();
            }
            String translated = translationClient.translate(body, targetLanguage);
            MessageTranslation stored = persistTranslation(
                    message.getMessageUuid(),
                    targetLanguage,
                    translated,
                    Instant.now()
            );
            created.complete(stored.getText());
            return stored.getText();
        } catch (RuntimeException exception) {
            created.completeExceptionally(exception);
            throw exception;
        } finally {
            inFlightTranslations.remove(flightKey, created);
        }
    }

    private String awaitTranslation(CompletableFuture<String> future) {
        try {
            return future.join();
        } catch (CompletionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof BusinessException businessException) {
                throw businessException;
            }
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new BusinessException(ErrorCode.TRANSLATION_FAILED);
        }
    }

    private void reserveTranslateSlot(UUID memberId) {
        Instant now = Instant.now();
        String key = memberId.toString();
        while (true) {
            TranslateRateWindow current = translateRateWindows.get(key);
            if (current != null
                    && current.lockedUntil() != null
                    && current.lockedUntil().isAfter(now)) {
                throw new BusinessException(ErrorCode.TRANSLATION_LOCKED);
            }
            List<Instant> recent = current == null
                    ? List.of()
                    : current.recentAt().stream()
                    .filter(at -> at.isAfter(now.minusSeconds(1)))
                    .toList();
            if (recent.size() >= TRANSLATE_BURST_LIMIT) {
                TranslateRateWindow locked = new TranslateRateWindow(
                        recent,
                        now.plusSeconds(TRANSLATE_LOCK_SECONDS)
                );
                if (replaceTranslateWindow(key, current, locked)) {
                    throw new BusinessException(ErrorCode.TRANSLATION_LOCKED);
                }
                continue;
            }
            List<Instant> nextRecent = new ArrayList<>(recent);
            nextRecent.add(now);
            Instant previousLock = current == null ? null : current.lockedUntil();
            Instant nextLock = previousLock != null && previousLock.isAfter(now) ? previousLock : null;
            TranslateRateWindow updated = new TranslateRateWindow(nextRecent, nextLock);
            if (replaceTranslateWindow(key, current, updated)) {
                return;
            }
        }
    }

    private boolean replaceTranslateWindow(
            String key,
            TranslateRateWindow expected,
            TranslateRateWindow updated
    ) {
        if (expected == null) {
            return translateRateWindows.putIfAbsent(key, updated) == null;
        }
        return translateRateWindows.replace(key, expected, updated);
    }

    private String normalizeTargetLanguage(String targetLanguage) {
        if (targetLanguage == null || targetLanguage.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String normalized = targetLanguage.trim().toLowerCase(Locale.ROOT);
        // Google이 지원하는 ceb, fil 등 3글자 코드도 허용
        if (!normalized.matches("^[a-z]{2,3}(-[a-z0-9]{2,8})*$")) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        return normalized;
    }

    private record TranslateRateWindow(List<Instant> recentAt, Instant lockedUntil) {
    }

    private MessageTranslation findCachedTranslation(ChatMessage message, String targetLanguage) {
        if (message.getTranslations() == null) {
            return null;
        }
        return message.getTranslations().stream()
                .filter(item -> targetLanguage.equalsIgnoreCase(item.getLanguage()))
                .findFirst()
                .orElse(null);
    }

    private MessageTranslation persistTranslation(
            String messageUuid,
            String targetLanguage,
            String translatedText,
            Instant translatedAt
    ) {
        MessageTranslation translation = MessageTranslation.builder()
                .language(targetLanguage)
                .text(translatedText)
                .provider(TRANSLATION_PROVIDER)
                .translatedAt(translatedAt)
                .build();
        // translations.language $ne 는 다른 언어가 있으면 잘못 매칭되므로 elemMatch 로 캐시 유무를 본다
        Query query = Query.query(Criteria.where("message_uuid").is(messageUuid)
                .and("translations").not().elemMatch(Criteria.where("language").is(targetLanguage)));
        Update update = new Update().push("translations", translation);
        var result = mongoTemplate.updateFirst(query, update, ChatMessage.class);
        if (result.getModifiedCount() > 0) {
            return translation;
        }
        ChatMessage latest = messageRepository.findByMessageUuid(messageUuid)
                .orElseThrow(() -> new BusinessException(ErrorCode.MESSAGE_NOT_FOUND));
        MessageTranslation cached = findCachedTranslation(latest, targetLanguage);
        if (cached != null) {
            return cached;
        }
        throw new BusinessException(ErrorCode.TRANSLATION_FAILED);
    }

    private MessageTranslateResponse toTranslateResponse(
            UUID messageId,
            String targetLanguage,
            String translatedContent
    ) {
        return MessageTranslateResponse.builder()
                .messageId(messageId)
                .targetLanguage(targetLanguage)
                .translatedContent(translatedContent)
                .build();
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

    private boolean recordMessageOnRoom(
            String roomUuid,
            String senderUuid,
            Instant sentAt,
            String messagePreview
    ) {
        if (failRoomEffect) {
            failRoomEffect = false;
            throw new IllegalStateException("방 갱신 실패");
        }
        Date sentAtDate = Date.from(sentAt);
        Document newerMissing = new Document("$or", List.of(
                new Document("$eq", Arrays.asList("$last_message_at", null)),
                new Document("$lt", Arrays.asList("$last_message_at", sentAtDate))
        ));
        Document incremented = new Document("$mergeObjects", List.of(
                "$$p",
                new Document("unread_count", new Document("$add", Arrays.asList("$$p.unread_count", 1)))
        ));
        Document participants = new Document("$map", new Document()
                .append("input", "$participants")
                .append("as", "p")
                .append("in", new Document("$cond", List.of(
                        new Document("$ne", Arrays.asList("$$p.member_uuid", senderUuid)),
                        incremented,
                        "$$p"
                ))));
        Document update = new Document("$set", new Document()
                .append("participants", participants)
                .append("last_message_at", new Document("$cond", List.of(newerMissing, sentAtDate, "$last_message_at")))
                .append("last_message_preview", new Document("$cond", List.of(
                        newerMissing,
                        new Document("$literal", messagePreview),
                        "$last_message_preview"
                )))
                .append("updated_at", new Document("$cond", List.of(newerMissing, sentAtDate, "$updated_at"))));
        Document after = mongoTemplate.getCollection(mongoTemplate.getCollectionName(ChatRoom.class))
                .findOneAndUpdate(
                        new Document("room_uuid", roomUuid),
                        List.of(update),
                        new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER)
                );
        if (after == null) {
            throw new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND);
        }
        Date lastMessageAt = after.getDate("last_message_at");
        return lastMessageAt != null && lastMessageAt.getTime() == sentAtDate.getTime();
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
                try {
                    decrementOtherUnreadIfPositive(roomUuid, senderUuid);
                } catch (RuntimeException ex) {
                    log.error("안 읽은 수 보상 실패. roomUuid={}", roomUuid, ex);
                }
            }
            if (previewUpdated) {
                restorePreview(roomUuid, beforeReserve, sentAt);
            }
            restoreSendSlot(roomUuid, senderUuid, beforeReserve, sentAt);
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

    private void decrementOtherUnreadIfPositive(String roomUuid, String senderUuid) {
        mongoTemplate.updateFirst(
                Query.query(Criteria.where("room_uuid").is(roomUuid)),
                new Update()
                        .inc("participants.$[other].unread_count", -1)
                        .filterArray(new Criteria().andOperator(
                                Criteria.where("other.member_uuid").ne(senderUuid),
                                Criteria.where("other.unread_count").gt(0)
                        )),
                ChatRoom.class
        );
    }

    private void restoreSendSlot(
            String roomUuid,
            String senderUuid,
            ChatRoom beforeReserve,
            Instant sentAt
    ) {
        ChatParticipant previous = beforeReserve.findParticipant(senderUuid)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER));
        Date sentAtDate = Date.from(sentAt);
        Date lockUntil = Date.from(sentAt.plusSeconds(SEND_LOCK_SECONDS));
        Date previousLock = previous.getSendLockedUntil() == null ? null : Date.from(previous.getSendLockedUntil());
        Document recentWithoutThisSend = new Document("$filter", new Document()
                .append("input", new Document("$ifNull", List.of("$$p.recent_send_at", List.of())))
                .append("as", "t")
                .append("cond", new Document("$ne", List.of("$$t", sentAtDate))));
        Document restoredSender = new Document("$mergeObjects", List.of(
                "$$p",
                new Document("recent_send_at", recentWithoutThisSend)
                        // List.of는 null을 거절해서, 이전 잠금이 없으면 슬롯 복원 전체가 중단된다.
                        .append("send_locked_until", new Document("$cond", Arrays.asList(
                                new Document("$eq", List.of("$$p.send_locked_until", lockUntil)),
                                previousLock,
                                "$$p.send_locked_until"
                        )))
        ));
        Document update = new Document("$set", new Document("participants", new Document("$map", new Document()
                .append("input", "$participants")
                .append("as", "p")
                .append("in", new Document("$cond", List.of(
                        new Document("$eq", List.of("$$p.member_uuid", senderUuid)),
                        restoredSender,
                        "$$p"
                ))))));
        mongoTemplate.getCollection(mongoTemplate.getCollectionName(ChatRoom.class))
                .updateOne(new Document("room_uuid", roomUuid), List.of(update));
    }

    private String normalizeBody(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        return content.trim();
    }

    private List<MessageMedia> toMedia(List<String> mediaKeys, String roomUuid, String memberUuid) {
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
            String objectKey = mediaKey.trim();
            String extension = requireIssuedMediaKey(objectKey, roomUuid, memberUuid);
            media.add(MessageMedia.builder()
                    .objectKey(objectKey)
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

    /**
     * upload-url 발급 형식만 허용: chats/{roomUuid}/{memberUuid}/{uuid}.{ext}
     */
    private String requireIssuedMediaKey(String objectKey, String roomUuid, String memberUuid) {
        String requiredPrefix = "chats/" + roomUuid + "/" + memberUuid + "/";
        if (!objectKey.startsWith(requiredPrefix)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String rest = objectKey.substring(requiredPrefix.length());
        if (rest.isBlank() || rest.contains("/") || rest.contains("\\") || rest.contains("..")) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        int dot = rest.lastIndexOf('.');
        if (dot <= 0 || dot == rest.length() - 1) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String fileId = rest.substring(0, dot);
        try {
            UUID.fromString(fileId);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        return extensionOf(rest);
    }

    private String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String extension = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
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

    private MessageResponse appendWarningOrCompensate(
            String roomUuid,
            String senderUuid,
            String body,
            Instant sentAt,
            ChatMessage saved,
            ChatRoom beforeReserve
    ) {
        WarningCode warningCode = ChatWarningDetector.detect(body);
        if (warningCode == null) {
            return null;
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
        ChatMessage warningSaved = null;
        try {
            warningSaved = messageRepository.save(warning);
            recordMessageOnRoom(roomUuid, senderUuid, warningAt, warningBody);
        } catch (RuntimeException ex) {
            if (warningSaved != null) {
                messageRepository.delete(warningSaved);
            }
            compensateFailedSend(roomUuid, senderUuid, saved, true, true, beforeReserve, sentAt);
            throw ex;
        }
        return toResponse(warningSaved);
    }

    private void publishQuietly(MessageResponse message) {
        try {
            chatMessageBroadcaster.publish(message);
        } catch (RuntimeException exception) {
            log.warn("채팅 메시지 푸시에 실패. messageId={}", message.getMessageId(), exception);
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
