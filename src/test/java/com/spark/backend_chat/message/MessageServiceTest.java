package com.spark.backend_chat.message;

import com.spark.backend_chat.common.client.TranslationClient;
import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.message.document.ChatMessage;
import com.spark.backend_chat.message.dto.request.MessageSendRequest;
import com.spark.backend_chat.message.dto.request.MessageTranslateRequest;
import com.spark.backend_chat.message.dto.request.SystemMessageCreateRequest;
import com.spark.backend_chat.message.dto.response.MessageResponse;
import com.spark.backend_chat.message.dto.response.MessageTranslateResponse;
import com.spark.backend_chat.message.enums.SystemCode;
import com.spark.backend_chat.message.enums.WarningCode;
import com.spark.backend_chat.message.repository.MessageRepository;
import com.spark.backend_chat.message.service.MessageService;
import com.spark.backend_chat.message.websocket.ChatMessageBroadcaster;
import com.spark.backend_chat.support.MongoTestSupport;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.enums.ChatRoomStatus;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import com.spark.backend_chat.room.service.ChatRoomService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.bson.Document;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
class MessageServiceTest extends MongoTestSupport {

    @Autowired
    private MessageService messageService;

    @Autowired
    private ChatRoomService chatRoomService;

    @Autowired
    private ChatRoomRepository chatRoomRepository;

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @MockitoSpyBean
    private ChatMessageBroadcaster chatMessageBroadcaster;

    @MockitoBean
    private TranslationClient translationClient;

    private String roomUuid;

    @AfterEach
    void cleanUp() {
        if (roomUuid != null) {
            messageRepository.deleteByRoomUuid(roomUuid);
            chatRoomRepository.findByRoomUuid(roomUuid).ifPresent(chatRoomRepository::delete);
        }
    }

    @Test
    void sendAndList_visibleToParticipantAndRoomList() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);

        messageService.sendMessage(roomId, buyerId, request("안녕하세요", List.of()));

        assertThat(messageService.getMessages(roomId, sellerId))
                .hasSize(1)
                .first()
                .extracting((message) -> message.getContent())
                .isEqualTo("안녕하세요");
        assertThat(chatRoomService.getChatRooms(sellerId))
                .hasSize(1)
                .first()
                .satisfies((room) -> {
                    assertThat(room.getLastMessagePreview()).isEqualTo("안녕하세요");
                    assertThat(room.getUnreadCount()).isEqualTo(1);
                });
        assertThat(chatRoomService.getChatRooms(buyerId).get(0).getUnreadCount()).isZero();
        assertThatThrownBy(() -> messageService.getMessages(roomId, UUID.randomUUID()))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_AUTHORIZED_OTHER);
    }

    @Test
    void sixthSendWithinOneSecond_isLocked() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);

        for (int i = 0; i < 5; i++) {
            messageService.sendMessage(roomId, buyerId, request("m" + i, List.of()));
        }

        assertThatThrownBy(() -> messageService.sendMessage(roomId, buyerId, request("m5", List.of())))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MESSAGE_SEND_LOCKED);
    }

    @Test
    void concurrentFifthSend_allowsOnlyOne() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        rememberFourRecentSends(buyerId);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger locked = new AtomicInteger();
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < 2; i++) {
            int index = i;
            pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    messageService.sendMessage(roomId, buyerId, request("parallel" + index, List.of()));
                    success.incrementAndGet();
                } catch (BusinessException ex) {
                    if (ex.getErrorCode() == ErrorCode.MESSAGE_SEND_LOCKED) {
                        locked.incrementAndGet();
                    } else {
                        errors.add(ex);
                    }
                } catch (RuntimeException ex) {
                    errors.add(ex);
                } finally {
                    done.countDown();
                }
                return null;
            });
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        pool.shutdown();

        assertThat(errors).isEmpty();
        assertThat(success).hasValue(1);
        assertThat(locked).hasValue(1);
        assertThat(messageRepository.findByRoomUuidOrderByCreatedAtAsc(roomUuid)).hasSize(1);
    }

    @Test
    void lockRemainsAfterOneSecond() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        rememberFourRecentSends(buyerId);

        messageService.sendMessage(roomId, buyerId, request("fifth", List.of()));
        Thread.sleep(1100);

        assertThatThrownBy(() -> messageService.sendMessage(roomId, buyerId, request("later", List.of())))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MESSAGE_SEND_LOCKED);
        ChatParticipant sender = chatRoomRepository.findByRoomUuid(roomUuid)
                .orElseThrow()
                .findParticipant(buyerId.toString())
                .orElseThrow();
        assertThat(sender.getSendLockedUntil()).isAfter(Instant.now().plusSeconds(8));
    }

    @Test
    void olderSend_doesNotOverwriteNewerPreview() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);

        messageService.sendMessage(roomId, buyerId, request("first", List.of()));
        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow();
        Instant future = Instant.now().plusSeconds(30);
        int unread = room.findParticipant(sellerId.toString()).orElseThrow().getUnreadCount();
        room.setLastMessageAt(future);
        room.setLastMessagePreview("newer");
        chatRoomRepository.save(room);

        messageService.sendMessage(roomId, buyerId, request("late", List.of()));

        ChatRoom after = chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow();
        assertThat(after.getLastMessagePreview()).isEqualTo("newer");
        assertThat(after.getLastMessageAt().toEpochMilli()).isEqualTo(future.toEpochMilli());
        assertThat(after.findParticipant(sellerId.toString()).orElseThrow().getUnreadCount()).isEqualTo(unread + 1);
    }

    @Test
    void translateMessage_callsGoogleAndCachesByLanguage() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        MessageResponse sent = messageService.sendMessage(roomId, buyerId, request("안녕하세요", List.of()));
        when(translationClient.translate("안녕하세요", "en")).thenReturn("Hello");

        MessageTranslateResponse first = messageService.translateMessage(
                sent.getMessageId(),
                sellerId,
                translateRequest("EN")
        );
        MessageTranslateResponse second = messageService.translateMessage(
                sent.getMessageId(),
                sellerId,
                translateRequest("en")
        );

        assertThat(first.getTranslatedContent()).isEqualTo("Hello");
        assertThat(first.getTargetLanguage()).isEqualTo("en");
        assertThat(second.getTranslatedContent()).isEqualTo("Hello");
        verify(translationClient, times(1)).translate("안녕하세요", "en");
        ChatMessage stored = messageRepository.findByMessageUuid(sent.getMessageId().toString()).orElseThrow();
        assertThat(stored.getTranslations()).hasSize(1);
        assertThat(stored.getTranslations().get(0).getProvider()).isEqualTo("google");
    }

    @Test
    void translateMessage_rejectsNonParticipantAndBlankBody() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        MessageResponse text = messageService.sendMessage(roomId, buyerId, request("hello", List.of()));
        MessageResponse mediaOnly = messageService.sendMessage(
                roomId,
                buyerId,
                request(null, List.of(chatMediaKey(buyerId)))
        );

        assertThatThrownBy(() -> messageService.translateMessage(
                text.getMessageId(),
                UUID.randomUUID(),
                translateRequest("ko")
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_AUTHORIZED_OTHER);
        assertThatThrownBy(() -> messageService.translateMessage(
                mediaOnly.getMessageId(),
                buyerId,
                translateRequest("ko")
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
        verify(translationClient, times(0)).translate(anyString(), anyString());
    }

    @Test
    void translateMessage_acceptsThreeLetterLanguageAndSharesInFlight() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        MessageResponse sent = messageService.sendMessage(roomId, buyerId, request("hello", List.of()));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(translationClient.translate(eq("hello"), eq("ceb"))).thenAnswer(invocation -> {
            started.countDown();
            if (!release.await(3, TimeUnit.SECONDS)) {
                throw new IllegalStateException("release timeout");
            }
            return "Kumusta";
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> messageService.translateMessage(
                    sent.getMessageId(),
                    buyerId,
                    translateRequest("ceb")
            ));
            assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
            var second = pool.submit(() -> messageService.translateMessage(
                    sent.getMessageId(),
                    sellerId,
                    translateRequest("ceb")
            ));
            release.countDown();

            assertThat(first.get(3, TimeUnit.SECONDS).getTranslatedContent()).isEqualTo("Kumusta");
            assertThat(second.get(3, TimeUnit.SECONDS).getTranslatedContent()).isEqualTo("Kumusta");
            verify(translationClient, times(1)).translate("hello", "ceb");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void translateMessage_locksAfterBurstWithoutCache() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        // 전송 레이트리밋과 분리하려고 메시지는 repository에 직접 넣는다
        List<UUID> messageIds = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String messageUuid = UUID.randomUUID().toString();
            messageRepository.save(ChatMessage.builder()
                    .messageUuid(messageUuid)
                    .roomUuid(roomUuid)
                    .senderUuid(buyerId.toString())
                    .senderRole(com.spark.backend_chat.message.enums.SenderRole.BUYER)
                    .messageType(com.spark.backend_chat.message.enums.MessageType.TEXT)
                    .body("m" + i)
                    .createdAt(Instant.now())
                    .build());
            messageIds.add(UUID.fromString(messageUuid));
        }
        when(translationClient.translate(anyString(), eq("en"))).thenAnswer(invocation -> "T-" + invocation.getArgument(0));

        for (int i = 0; i < 5; i++) {
            messageService.translateMessage(messageIds.get(i), sellerId, translateRequest("en"));
        }

        assertThatThrownBy(() -> messageService.translateMessage(
                messageIds.get(5),
                sellerId,
                translateRequest("en")
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.TRANSLATION_LOCKED);
        verify(translationClient, times(5)).translate(anyString(), eq("en"));
    }

    @Test
    void mediaWithoutUploadSize_storesNullFileSize() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        String objectKey = chatMediaKey(buyerId);

        MessageResponse sent = messageService.sendMessage(
                UUID.fromString(roomUuid),
                buyerId,
                request(null, List.of(objectKey))
        );

        assertThat(sent.getMediaKeys()).containsExactly(objectKey);
        assertThat(sent.getMediaUrls()).containsExactly("https://cdn.example.com/" + objectKey);

        ChatMessage storedMessage = messageRepository.findByRoomUuidOrderByCreatedAtAsc(roomUuid).get(0);
        assertThat(storedMessage.getMedia()).hasSize(1);
        assertThat(storedMessage.getMedia().get(0).getObjectKey()).isEqualTo(objectKey);
        assertThat(storedMessage.getMedia().get(0).getFileSize()).isNull();
        Document media = mongoTemplate.getCollection("messages")
                .find(new Document("room_uuid", roomUuid))
                .first()
                .getList("media", Document.class)
                .get(0);
        assertThat(media).containsKey("file_size");
        assertThat(media.get("file_size")).isNull();
    }

    @Test
    void sendMessage_rejectsForeignOrMalformedMediaKey() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);

        assertThatThrownBy(() -> messageService.sendMessage(
                roomId,
                buyerId,
                request(null, List.of(chatMediaKey(sellerId)))
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> messageService.sendMessage(
                roomId,
                buyerId,
                request(null, List.of("chat/" + UUID.randomUUID() + ".png"))
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> messageService.sendMessage(
                roomId,
                buyerId,
                request(null, List.of("photo.png"))
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> messageService.sendMessage(
                roomId,
                buyerId,
                request(null, List.of("product/" + buyerId + "/" + UUID.randomUUID() + ".png"))
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThat(messageRepository.findByRoomUuidOrderByCreatedAtAsc(roomUuid)).isEmpty();
    }

    @Test
    void markRead_clearsOnlyRequesterUnread() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        messageService.sendMessage(roomId, buyerId, request("읽음 전", List.of()));
        ChatRoom beforeRead = chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow();
        beforeRead.findParticipant(buyerId.toString()).orElseThrow().setUnreadCount(3);
        chatRoomRepository.save(beforeRead);

        assertThat(chatRoomService.markRead(roomId, sellerId).getUnreadCount()).isZero();

        ChatRoom afterRead = chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow();
        assertThat(afterRead.findParticipant(sellerId.toString()).orElseThrow().getUnreadCount()).isZero();
        assertThat(afterRead.findParticipant(buyerId.toString()).orElseThrow().getUnreadCount()).isEqualTo(3);
    }

    @Test
    void createSystemMessage_storesPurchaseCardAndUnread() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        UUID purchaseId = UUID.randomUUID();

        var created = messageService.createSystemMessage(
                roomId,
                buyerId,
                systemRequest(SystemCode.PURCHASE_REQUEST, purchaseId, null)
        );

        assertThat(created.getSystemCode()).isEqualTo(SystemCode.PURCHASE_REQUEST);
        assertThat(created.getPurchaseId()).isEqualTo(purchaseId);
        assertThat(created.getSenderId()).isNull();
        assertThat(messageService.getMessages(roomId, sellerId)).hasSize(1);
        assertThat(chatRoomService.getChatRooms(sellerId).get(0).getUnreadCount()).isEqualTo(1);
    }

    @Test
    void externalPaymentText_appendsWarningMessage() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);

        messageService.sendMessage(roomId, buyerId, request("카카오페이로 보내주세요", List.of()));

        var messages = messageService.getMessages(roomId, sellerId);
        assertThat(messages).hasSize(2);
        assertThat(messages.get(1).getWarningCode()).isEqualTo(WarningCode.EXTERNAL_PAYMENT);
        assertThat(messages.get(1).getSystemCode()).isEqualTo(SystemCode.EXTERNAL_PAYMENT_WARNING);
        assertThat(chatRoomService.getChatRooms(sellerId).get(0).getUnreadCount()).isEqualTo(2);
    }

    @Test
    void roomUpdateFailure_removesSystemCardAndKeepsUnread() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        setField(messageService, "failRoomEffect", true);

        assertThatThrownBy(() -> messageService.createSystemMessage(
                UUID.fromString(roomUuid),
                buyerId,
                systemRequest(SystemCode.PURCHASE_REQUEST, UUID.randomUUID(), null)
        )).isInstanceOf(IllegalStateException.class);

        assertThat(messageRepository.findByRoomUuidOrderByCreatedAtAsc(roomUuid)).isEmpty();
        assertThat(chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow()
                .findParticipant(sellerId.toString()).orElseThrow()
                .getUnreadCount()).isZero();
    }

    @Test
    void dollarPrefixedBody_keepsPreviewLiteral() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();

        messageService.sendMessage(UUID.fromString(roomUuid), buyerId, request("$100 입금", List.of()));

        assertThat(chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow().getLastMessagePreview())
                .isEqualTo("$100 입금");
    }

    @Test
    void fifthSendFailureWithoutPriorLock_clearsReservationAndLock() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        rememberFourRecentSends(buyerId);
        setField(messageService, "failRoomEffect", true);

        assertThatThrownBy(() -> messageService.sendMessage(
                UUID.fromString(roomUuid),
                buyerId,
                request("다섯", List.of())
        )).isInstanceOf(IllegalStateException.class);

        ChatParticipant buyer = chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow()
                .findParticipant(buyerId.toString())
                .orElseThrow();
        assertThat(messageRepository.findByRoomUuidOrderByCreatedAtAsc(roomUuid)).isEmpty();
        assertThat(buyer.getSendLockedUntil()).isNull();
        assertThat(buyer.getRecentSendAt()).hasSize(4);
    }

    @Test
    void failedSendCompensation_keepsLaterSendSlotAndZeroUnread() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        ChatRoom beforeSend = saveRoom(buyerId, sellerId);
        roomUuid = beforeSend.getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        messageService.sendMessage(roomId, buyerId, request("먼저", List.of()));

        ChatRoom afterSend = chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow();
        Instant later = Instant.now().plusSeconds(5);
        ChatParticipant buyer = afterSend.findParticipant(buyerId.toString()).orElseThrow();
        List<Instant> recent = new ArrayList<>(buyer.getRecentSendAt());
        recent.add(later);
        buyer.setRecentSendAt(recent);
        afterSend.findParticipant(sellerId.toString()).orElseThrow().setUnreadCount(0);
        chatRoomRepository.save(afterSend);

        ChatMessage saved = messageRepository.findByRoomUuidOrderByCreatedAtAsc(roomUuid).get(0);
        var compensate = MessageService.class.getDeclaredMethod(
                "compensateFailedSend",
                String.class,
                String.class,
                ChatMessage.class,
                boolean.class,
                boolean.class,
                ChatRoom.class,
                Instant.class
        );
        compensate.setAccessible(true);
        compensate.invoke(
                messageService,
                roomUuid,
                buyerId.toString(),
                saved,
                true,
                true,
                beforeSend,
                saved.getCreatedAt()
        );

        ChatRoom restored = chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow();
        assertThat(messageRepository.findByRoomUuidOrderByCreatedAtAsc(roomUuid)).isEmpty();
        assertThat(restored.findParticipant(sellerId.toString()).orElseThrow().getUnreadCount()).isZero();
        assertThat(restored.findParticipant(buyerId.toString()).orElseThrow().getRecentSendAt())
                .isNotEmpty()
                .anyMatch((sentAt) -> Math.abs(sentAt.toEpochMilli() - later.toEpochMilli()) < 1000);
    }

    private ChatRoom saveRoom(UUID buyerId, UUID sellerId) {
        Instant now = Instant.now();
        ChatRoom room = ChatRoom.builder()
                .roomUuid(UUID.randomUUID().toString())
                .productUuid(UUID.randomUUID().toString())
                .buyerUuid(buyerId.toString())
                .sellerUuid(sellerId.toString())
                .status(ChatRoomStatus.OPEN)
                .participants(List.of(
                        ChatParticipant.builder()
                                .memberUuid(buyerId.toString())
                                .role(ParticipantRole.BUYER)
                                .unreadCount(0)
                                .build(),
                        ChatParticipant.builder()
                                .memberUuid(sellerId.toString())
                                .role(ParticipantRole.SELLER)
                                .unreadCount(0)
                                .build()
                ))
                .createdAt(now)
                .updatedAt(now)
                .build();
        return chatRoomRepository.save(room);
    }

    @Test
    void warningIsPublishedAfterTheSavedMessage() throws Exception {
        // publish 호출 순서. 같은 세션 수신 순서는 WebSocketConfig setPreservePublishOrder(true)가 보장한다
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);

        messageService.sendMessage(roomId, buyerId, request("계좌이체 해주세요", List.of()));

        ArgumentCaptor<MessageResponse> published = ArgumentCaptor.forClass(MessageResponse.class);
        verify(chatMessageBroadcaster, times(2)).publish(published.capture());
        assertThat(published.getAllValues().get(0).getWarningCode()).isNull();
        assertThat(published.getAllValues().get(0).getContent()).isEqualTo("계좌이체 해주세요");
        assertThat(published.getAllValues().get(1).getWarningCode()).isEqualTo(WarningCode.EXTERNAL_PAYMENT);
    }

    @Test
    void pushFailureKeepsTheSavedMessage() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        doThrow(new RuntimeException("push down")).when(chatMessageBroadcaster).publish(any());

        MessageResponse saved = messageService.sendMessage(roomId, buyerId, request("안녕하세요", List.of()));

        assertThat(saved.getMessageId()).isNotNull();
        assertThat(messageService.getMessages(roomId, sellerId)).hasSize(1);
    }

    private void rememberFourRecentSends(UUID buyerId) {
        Instant now = Instant.now();
        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow();
        room.findParticipant(buyerId.toString()).orElseThrow().setRecentSendAt(List.of(
                now.minusMillis(400),
                now.minusMillis(300),
                now.minusMillis(200),
                now.minusMillis(100)
        ));
        chatRoomRepository.save(room);
    }

    private SystemMessageCreateRequest systemRequest(
            SystemCode systemCode,
            UUID purchaseId,
            String content
    ) throws Exception {
        SystemMessageCreateRequest request = new SystemMessageCreateRequest();
        setField(request, "systemCode", systemCode);
        setField(request, "purchaseId", purchaseId);
        setField(request, "content", content);
        return request;
    }

    private String chatMediaKey(UUID memberId) {
        return "chat/" + memberId + "/" + UUID.randomUUID() + ".png";
    }

    private MessageSendRequest request(String content, List<String> mediaKeys) throws Exception {
        MessageSendRequest request = new MessageSendRequest();
        setField(request, "content", content);
        setField(request, "mediaKeys", mediaKeys);
        return request;
    }

    private MessageTranslateRequest translateRequest(String targetLanguage) throws Exception {
        MessageTranslateRequest request = new MessageTranslateRequest();
        setField(request, "targetLanguage", targetLanguage);
        return request;
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
