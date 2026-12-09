package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

import java.security.Principal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoomSubscriptionGuardTest {

    @Test
    void onSubscribe_closesWhenLeaveHappenedBeforeRegistration() {
        UUID memberId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        ChatRoomRepository chatRoomRepository = mock(ChatRoomRepository.class);
        RoomSubscriptionCloser closer = mock(RoomSubscriptionCloser.class);
        ChatRoom leftRoom = ChatRoom.builder()
                .roomUuid(roomId.toString())
                .participants(List.of(
                        ChatParticipant.builder()
                                .memberUuid(memberId.toString())
                                .role(ParticipantRole.BUYER)
                                .unreadCount(0)
                                .leftAt(java.time.Instant.now())
                                .build()
                ))
                .build();
        when(chatRoomRepository.findByRoomUuid(roomId.toString())).thenReturn(Optional.of(leftRoom));

        new RoomSubscriptionGuard(chatRoomRepository, closer)
                .onSubscribe(subscribeEvent(memberId, roomId));

        verify(closer).close(roomId, memberId);
    }

    @Test
    void onSubscribe_keepsSubscriptionForActiveParticipant() {
        UUID memberId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        ChatRoomRepository chatRoomRepository = mock(ChatRoomRepository.class);
        RoomSubscriptionCloser closer = mock(RoomSubscriptionCloser.class);
        ChatRoom activeRoom = ChatRoom.builder()
                .roomUuid(roomId.toString())
                .participants(List.of(
                        ChatParticipant.builder()
                                .memberUuid(memberId.toString())
                                .role(ParticipantRole.BUYER)
                                .unreadCount(0)
                                .build()
                ))
                .build();
        when(chatRoomRepository.findByRoomUuid(roomId.toString())).thenReturn(Optional.of(activeRoom));

        new RoomSubscriptionGuard(chatRoomRepository, closer)
                .onSubscribe(subscribeEvent(memberId, roomId));

        verify(closer, never()).close(roomId, memberId);
    }

    private static SessionSubscribeEvent subscribeEvent(UUID memberId, UUID roomId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(ChatMessageBroadcaster.ROOM_TOPIC_PREFIX + roomId);
        accessor.setUser(new Principal() {
            @Override
            public String getName() {
                return memberId.toString();
            }
        });
        accessor.setLeaveMutable(true);
        return new SessionSubscribeEvent(new Object(), MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders()));
    }
}
