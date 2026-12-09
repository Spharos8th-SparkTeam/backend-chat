package com.spark.backend_chat.message.websocket;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionUnsubscribeEvent;

import java.security.Principal;
import java.util.UUID;

@Slf4j
@Component
public class RoomSubscriptionCloser {

    private final SimpUserRegistry userRegistry;
    private final MessageChannel clientInboundChannel;
    private final ApplicationEventPublisher eventPublisher;

    public RoomSubscriptionCloser(
            SimpUserRegistry userRegistry,
            @Qualifier("clientInboundChannel") MessageChannel clientInboundChannel,
            ApplicationEventPublisher eventPublisher
    ) {
        this.userRegistry = userRegistry;
        this.clientInboundChannel = clientInboundChannel;
        this.eventPublisher = eventPublisher;
    }

    public void close(UUID roomId, UUID memberId) {
        SimpUser user = userRegistry.getUser(memberId.toString());
        if (user == null) {
            return;
        }
        String destination = ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId;
        Principal principal = user.getPrincipal();
        for (SimpSession session : user.getSessions()) {
            for (SimpSubscription subscription : session.getSubscriptions()) {
                if (!destination.equals(subscription.getDestination())) {
                    continue;
                }
                unsubscribe(session.getId(), subscription.getId(), destination, memberId, principal);
            }
        }
    }

    private void unsubscribe(
            String sessionId,
            String subscriptionId,
            String destination,
            UUID memberId,
            Principal principal
    ) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId(subscriptionId);
        accessor.setDestination(destination);
        if (principal != null) {
            accessor.setUser(principal);
        }
        accessor.setLeaveMutable(true);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        try {
            if (clientInboundChannel.send(message)) {
                // 인바운드 주입은 StompSubProtocolHandler를 우회하므로 registry 동기화 이벤트를 직접 발행한다
                eventPublisher.publishEvent(new SessionUnsubscribeEvent(this, message));
            }
        } catch (RuntimeException exception) {
            log.warn(
                    "채팅방 구독 해제에 실패. memberId={}, sessionId={}",
                    memberId,
                    sessionId,
                    exception
            );
        }
    }
}
