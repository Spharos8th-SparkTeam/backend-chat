package com.spark.backend_chat.message.websocket;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.web.socket.messaging.SessionUnsubscribeEvent;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoomSubscriptionCloserTest {

    @Test
    void closeUnsubscribesEverySessionOnThatRoom() {
        UUID memberId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        String destination = ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId;
        SimpUserRegistry userRegistry = mock(SimpUserRegistry.class);
        MessageChannel clientInboundChannel = mock(MessageChannel.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        SimpUser user = mock(SimpUser.class);
        SimpSubscription firstRoom = subscription("sub-1", destination);
        SimpSubscription secondRoom = subscription("sub-2", destination);
        SimpSubscription otherRoom = subscription("sub-other", ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + UUID.randomUUID());
        SimpSession firstTab = session("tab-1", Set.of(firstRoom));
        SimpSession secondTab = session("tab-2", Set.of(secondRoom, otherRoom));
        when(userRegistry.getUser(memberId.toString())).thenReturn(user);
        when(user.getSessions()).thenReturn(Set.of(firstTab, secondTab));
        when(clientInboundChannel.send(any())).thenReturn(true);

        new RoomSubscriptionCloser(userRegistry, clientInboundChannel, eventPublisher).close(roomId, memberId);

        var sent = org.mockito.ArgumentCaptor.forClass(Message.class);
        verify(clientInboundChannel, times(2)).send(sent.capture());
        assertThat(sent.getAllValues())
                .extracting(RoomSubscriptionCloserTest::subscriptionId)
                .containsExactlyInAnyOrder("sub-1", "sub-2");
        assertThat(sent.getAllValues()).allSatisfy((message) -> {
            StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
            assertThat(accessor.getCommand()).isEqualTo(StompCommand.UNSUBSCRIBE);
            assertThat(accessor.getDestination()).isEqualTo(destination);
        });
        verify(eventPublisher, times(2)).publishEvent(any(SessionUnsubscribeEvent.class));
    }

    private static SimpSession session(String sessionId, Set<SimpSubscription> subscriptions) {
        SimpSession session = mock(SimpSession.class);
        when(session.getId()).thenReturn(sessionId);
        when(session.getSubscriptions()).thenReturn(subscriptions);
        return session;
    }

    private static SimpSubscription subscription(String subscriptionId, String destination) {
        SimpSubscription subscription = mock(SimpSubscription.class);
        when(subscription.getId()).thenReturn(subscriptionId);
        when(subscription.getDestination()).thenReturn(destination);
        return subscription;
    }

    private static String subscriptionId(Message<?> message) {
        return SimpMessageHeaderAccessor.getSubscriptionId(message.getHeaders());
    }
}
