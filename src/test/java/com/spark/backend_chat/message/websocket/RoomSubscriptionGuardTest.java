package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

import java.security.Principal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
        String destination = ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId;
        String sessionId = "session-1";
        String subscriptionId = "sub-1";

        ChatRoomRepository chatRoomRepository = mock(ChatRoomRepository.class);
        RoomSubscriptionCloser closer = mock(RoomSubscriptionCloser.class);
        SimpUserRegistry userRegistry = registryWithSubscription(memberId, sessionId, subscriptionId, destination);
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

        new RoomSubscriptionGuard(chatRoomRepository, closer, userRegistry, 5, 1)
                .onSubscribe(subscribeEvent(memberId, roomId, sessionId, subscriptionId));

        verify(closer).close(roomId, memberId);
    }

    @Test
    void onSubscribe_keepsSubscriptionForActiveParticipant() {
        UUID memberId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        String destination = ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId;
        String sessionId = "session-1";
        String subscriptionId = "sub-1";

        ChatRoomRepository chatRoomRepository = mock(ChatRoomRepository.class);
        RoomSubscriptionCloser closer = mock(RoomSubscriptionCloser.class);
        SimpUserRegistry userRegistry = registryWithSubscription(memberId, sessionId, subscriptionId, destination);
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

        new RoomSubscriptionGuard(chatRoomRepository, closer, userRegistry, 5, 1)
                .onSubscribe(subscribeEvent(memberId, roomId, sessionId, subscriptionId));

        verify(closer, never()).close(roomId, memberId);
    }

    private static SimpUserRegistry registryWithSubscription(
            UUID memberId,
            String sessionId,
            String subscriptionId,
            String destination
    ) {
        SimpSubscription subscription = mock(SimpSubscription.class);
        when(subscription.getId()).thenReturn(subscriptionId);
        when(subscription.getDestination()).thenReturn(destination);
        SimpSession session = mock(SimpSession.class);
        when(session.getId()).thenReturn(sessionId);
        when(session.getSubscriptions()).thenReturn(Set.of(subscription));
        SimpUser user = mock(SimpUser.class);
        when(user.getSessions()).thenReturn(Set.of(session));
        SimpUserRegistry userRegistry = mock(SimpUserRegistry.class);
        when(userRegistry.getUser(memberId.toString())).thenReturn(user);
        return userRegistry;
    }

    private static SessionSubscribeEvent subscribeEvent(
            UUID memberId,
            UUID roomId,
            String sessionId,
            String subscriptionId
    ) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId(subscriptionId);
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
