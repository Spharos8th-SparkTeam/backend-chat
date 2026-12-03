package com.spark.backend_chat.room;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.dto.request.ChatRoomCreateRequest;
import com.spark.backend_chat.room.enums.ChatRoomStatus;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import com.spark.backend_chat.room.service.ChatRoomService;
import com.spark.backend_chat.support.MongoTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest
class ChatRoomServiceReviewFixTest extends MongoTestSupport {

    @Autowired
    private ChatRoomService chatRoomService;

    @MockitoSpyBean
    private ChatRoomRepository chatRoomRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    private UUID buyerId;
    private UUID sellerId;
    private UUID productId;
    private UUID roomId;

    @AfterEach
    void cleanUp() {
        if (buyerId != null && productId != null) {
            chatRoomRepository.findByProductUuidAndBuyerUuid(productId.toString(), buyerId.toString())
                    .ifPresent(chatRoomRepository::delete);
        }
    }

    @Test
    void createChatRoom_isFeatureNotReady() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();

        assertThatThrownBy(() -> chatRoomService.createChatRoom(
                buyerId,
                createRequest(productId, sellerId)
        ))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FEATURE_NOT_READY);
    }

    @Test
    void concurrentLeave_keepsBothLeftAt() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        roomId = seedOpenRoom(buyerId, sellerId, productId);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);

        pool.submit(() -> {
            ready.countDown();
            start.await();
            chatRoomService.leaveChatRoom(roomId, buyerId);
            done.countDown();
            return null;
        });
        pool.submit(() -> {
            ready.countDown();
            start.await();
            chatRoomService.leaveChatRoom(roomId, sellerId);
            done.countDown();
            return null;
        });

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        pool.shutdown();

        ChatRoom room = chatRoomRepository.findByRoomUuid(roomId.toString()).orElseThrow();
        assertThat(room.findParticipant(buyerId.toString())).isPresent()
                .get()
                .extracting((participant) -> participant.getLeftAt())
                .isNotNull();
        assertThat(room.findParticipant(sellerId.toString())).isPresent()
                .get()
                .extracting((participant) -> participant.getLeftAt())
                .isNotNull();
    }

    @Test
    void markRead_repeatOnActiveParticipant_succeeds() {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        roomId = seedOpenRoom(buyerId, sellerId, productId);

        assertThat(chatRoomService.markRead(roomId, buyerId).getUnreadCount()).isZero();
        assertThat(chatRoomService.markRead(roomId, buyerId).getUnreadCount()).isZero();
    }

    @Test
    void markRead_leftBeforeUpdate_fails() {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        roomId = seedOpenRoom(buyerId, sellerId, productId);
        String roomUuid = roomId.toString();

        doAnswer((invocation) -> {
            ChatRoom found = mongoTemplate.findOne(
                    Query.query(Criteria.where("room_uuid").is(roomUuid)),
                    ChatRoom.class
            );
            mongoTemplate.updateFirst(
                    Query.query(Criteria.where("room_uuid").is(roomUuid)
                            .and("participants.member_uuid").is(buyerId.toString())),
                    new Update().set("participants.$.left_at", Instant.now()),
                    ChatRoom.class
            );
            return Optional.ofNullable(found);
        }).when(chatRoomRepository).findByRoomUuid(roomUuid);

        assertThatThrownBy(() -> chatRoomService.markRead(roomId, buyerId))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_AUTHORIZED_OTHER);
    }

    private UUID seedOpenRoom(UUID buyerId, UUID sellerId, UUID productId) {
        Instant now = Instant.now();
        UUID roomUuid = UUID.randomUUID();
        ChatRoom room = ChatRoom.builder()
                .roomUuid(roomUuid.toString())
                .productUuid(productId.toString())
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
        chatRoomRepository.save(room);
        return roomUuid;
    }

    private ChatRoomCreateRequest createRequest(UUID productId, UUID sellerId) throws Exception {
        ChatRoomCreateRequest request = new ChatRoomCreateRequest();
        setField(request, "productId", productId);
        setField(request, "sellerId", sellerId);
        return request;
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
