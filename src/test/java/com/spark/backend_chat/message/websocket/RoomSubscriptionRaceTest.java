package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SessionSubscribeEvent 시점에 registry가 비어 있어도, 브로커 등록 후 재검증으로
 * 늦게 올라온 구독이 회수되는지 검증한다.
 */
class RoomSubscriptionRaceTest {

    @Test
    void leaveBetweenAuthAndRegistration_stillRevokesLateSubscription() {
        UUID memberId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        String destination = ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId;
        String sessionId = "session-1";
        String subscriptionId = "sub-late";

        ChatRoomRepository chatRoomRepository = mock(ChatRoomRepository.class);
        SimpUserRegistry userRegistry = mock(SimpUserRegistry.class);
        AtomicReference<SimpUser> currentUser = new AtomicReference<>();
        AtomicInteger registryLookups = new AtomicInteger();
        when(userRegistry.getUser(memberId.toString())).thenAnswer(invocation -> {
            // 이벤트 직후 몇 번은 미등록 → 이후 late subscription 등장
            if (registryLookups.incrementAndGet() < 3) {
                return currentUser.get();
            }
            SimpSubscription lateSub = mock(SimpSubscription.class);
            when(lateSub.getId()).thenReturn(subscriptionId);
            when(lateSub.getDestination()).thenReturn(destination);
            SimpSession session = mock(SimpSession.class);
            when(session.getId()).thenReturn(sessionId);
            when(session.getSubscriptions()).thenReturn(Set.of(lateSub));
            SimpUser user = mock(SimpUser.class);
            when(user.getSessions()).thenReturn(Set.of(session));
            currentUser.set(user);
            return user;
        });

        MessageChannel inbound = mock(MessageChannel.class);
        AtomicReference<Message<?>> unsubscribed = new AtomicReference<>();
        when(inbound.send(any())).thenAnswer(invocation -> {
            unsubscribed.set(invocation.getArgument(0));
            return true;
        });

        RoomSubscriptionCloser closer = new RoomSubscriptionCloser(
                userRegistry,
                inbound,
                (event) -> {
                }
        );
        RoomSubscriptionGuard guard = new RoomSubscriptionGuard(
                chatRoomRepository,
                closer,
                userRegistry,
                10,
                1
        );

        ChatRoom leftRoom = ChatRoom.builder()
                .roomUuid(roomId.toString())
                .participants(List.of(
                        ChatParticipant.builder()
                                .memberUuid(memberId.toString())
                                .role(ParticipantRole.BUYER)
                                .unreadCount(0)
                                .leftAt(Instant.now())
                                .build()
                ))
                .build();
        when(chatRoomRepository.findByRoomUuid(roomId.toString())).thenReturn(Optional.of(leftRoom));

        // leave 시점: 아직 registry에 구독 없음 → close는 no-op
        closer.close(roomId, memberId);
        assertThat(unsubscribed.get()).isNull();

        guard.onSubscribe(subscribeEvent(memberId, roomId, sessionId, subscriptionId));

        assertThat(unsubscribed.get()).isNotNull();
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(unsubscribed.get());
        assertThat(accessor.getCommand()).isEqualTo(StompCommand.UNSUBSCRIBE);
        assertThat(accessor.getSubscriptionId()).isEqualTo(subscriptionId);
        assertThat(accessor.getDestination()).isEqualTo(destination);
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
        return new SessionSubscribeEvent(
                new Object(),
                MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders())
        );
    }
}
