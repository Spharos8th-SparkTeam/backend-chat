package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.message.dto.response.MessageResponse;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.enums.ChatRoomStatus;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import com.spark.backend_chat.room.service.ChatRoomService;
import com.spark.backend_chat.support.MongoTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * publish 는 DB 활성 참여자에게만 convertAndSendToUser 한다.
 * leave 이후 나간 회원은 전송 대상에서 빠진다.
 */
@SpringBootTest
class RoomSubscriptionBrokerIntegrationTest extends MongoTestSupport {

    @Autowired
    private ChatRoomRepository chatRoomRepository;

    @Autowired
    private ChatRoomService chatRoomService;

    @Autowired
    private ChatMessageBroadcaster chatMessageBroadcaster;

    @MockitoSpyBean
    private SimpMessagingTemplate messagingTemplate;

    private String roomUuid;

    @AfterEach
    void cleanUp() {
        if (roomUuid != null) {
            chatRoomRepository.findByRoomUuid(roomUuid).ifPresent(chatRoomRepository::delete);
        }
    }

    @Test
    void afterLeave_leftMemberDoesNotReceivePublish_activeMemberDoes() {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        String destination = ChatMessageBroadcaster.ROOM_QUEUE_PREFIX + roomId;
        MessageResponse before = message(roomId, "before-leave");

        chatMessageBroadcaster.publish(before);
        verify(messagingTemplate).convertAndSendToUser(eq(buyerId.toString()), eq(destination), eq(before));
        verify(messagingTemplate).convertAndSendToUser(eq(sellerId.toString()), eq(destination), eq(before));

        chatRoomService.leaveChatRoom(roomId, buyerId);
        MessageResponse after = message(roomId, "after-leave");
        chatMessageBroadcaster.publish(after);

        verify(messagingTemplate, never()).convertAndSendToUser(eq(buyerId.toString()), eq(destination), eq(after));
        verify(messagingTemplate).convertAndSendToUser(eq(sellerId.toString()), eq(destination), eq(after));
    }

    private ChatRoom saveRoom(UUID buyerId, UUID sellerId) {
        Instant now = Instant.now();
        return chatRoomRepository.save(ChatRoom.builder()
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
                .build());
    }

    private static MessageResponse message(UUID roomId, String content) {
        return MessageResponse.builder()
                .messageId(UUID.randomUUID())
                .chatRoomId(roomId)
                .content(content)
                .build();
    }
}