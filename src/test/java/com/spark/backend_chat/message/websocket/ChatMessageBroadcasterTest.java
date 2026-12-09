package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.message.dto.response.MessageResponse;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatMessageBroadcasterTest {

    @Test
    void publish_sendsOnlyToActiveParticipants() {
        UUID roomId = UUID.randomUUID();
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        UUID leftId = UUID.randomUUID();
        SimpMessagingTemplate messagingTemplate = mock(SimpMessagingTemplate.class);
        ChatRoomRepository chatRoomRepository = mock(ChatRoomRepository.class);
        when(chatRoomRepository.findByRoomUuid(roomId.toString())).thenReturn(Optional.of(
                ChatRoom.builder()
                        .roomUuid(roomId.toString())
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
                                        .build(),
                                ChatParticipant.builder()
                                        .memberUuid(leftId.toString())
                                        .role(ParticipantRole.BUYER)
                                        .unreadCount(0)
                                        .leftAt(Instant.now())
                                        .build()
                        ))
                        .build()
        ));
        MessageResponse message = MessageResponse.builder()
                .chatRoomId(roomId)
                .content("hello")
                .build();

        new ChatMessageBroadcaster(messagingTemplate, chatRoomRepository).publish(message);

        String destination = ChatMessageBroadcaster.ROOM_QUEUE_PREFIX + roomId;
        verify(messagingTemplate).convertAndSendToUser(eq(buyerId.toString()), eq(destination), eq(message));
        verify(messagingTemplate).convertAndSendToUser(eq(sellerId.toString()), eq(destination), eq(message));
        verify(messagingTemplate, never()).convertAndSendToUser(eq(leftId.toString()), eq(destination), eq(message));
    }
}
