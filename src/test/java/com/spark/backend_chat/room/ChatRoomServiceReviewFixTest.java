package com.spark.backend_chat.room;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.dto.request.ChatRoomCreateRequest;
import com.spark.backend_chat.room.dto.response.ChatRoomCreateResponse;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import com.spark.backend_chat.room.service.ChatRoomService;
import com.spark.backend_chat.support.MongoTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.lang.reflect.Field;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class ChatRoomServiceReviewFixTest extends MongoTestSupport {

    @Autowired
    private ChatRoomService chatRoomService;

    @Autowired
    private ChatRoomRepository chatRoomRepository;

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
    void concurrentLeave_keepsBothLeftAt() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();

        ChatRoomCreateResponse created = chatRoomService.createChatRoom(
                buyerId,
                createRequest(productId, sellerId)
        );
        roomId = created.getChatRoomId();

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
    void createAfterBuyerLeft_returnsConflict() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();

        ChatRoomCreateResponse created = chatRoomService.createChatRoom(
                buyerId,
                createRequest(productId, sellerId)
        );
        roomId = created.getChatRoomId();
        chatRoomService.leaveChatRoom(roomId, buyerId);

        assertThatThrownBy(() -> chatRoomService.createChatRoom(
                buyerId,
                createRequest(productId, sellerId)
        ))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CHAT_ROOM_ALREADY_LEFT);
    }

    @Test
    void reuseWithDifferentSeller_returnsInvalidRequest() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        UUID otherSellerId = UUID.randomUUID();

        chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId));

        assertThatThrownBy(() -> chatRoomService.createChatRoom(
                buyerId,
                createRequest(productId, otherSellerId)
        ))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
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
