package com.spark.backend_chat.message.websocket;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Slf4j
@Component
public class RoomSubscriptionCloser {

    private final SimpUserRegistry userRegistry;
    private final MessageChannel clientInboundChannel;

    public RoomSubscriptionCloser(
            SimpUserRegistry userRegistry,
            @Qualifier("clientInboundChannel") MessageChannel clientInboundChannel
    ) {
        this.userRegistry = userRegistry;
        this.clientInboundChannel = clientInboundChannel;
    }

    public void close(UUID roomId, UUID memberId) {
        SimpUser user = userRegistry.getUser(memberId.toString());
        if (user == null) {
            return;
        }
        String destination = ChatMessageBroadcaster.ROOM_TOPIC_PREFIX + roomId;
        for (SimpSession session : user.getSessions()) {
            for (SimpSubscription subscription : session.getSubscriptions()) {
                if (!destination.equals(subscription.getDestination())) {
                    continue;
                }
                unsubscribe(session.getId(), subscription.getId(), destination, memberId);
            }
        }
    }

    private void unsubscribe(String sessionId, String subscriptionId, String destination, UUID memberId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId(subscriptionId);
        accessor.setDestination(destination);
        accessor.setLeaveMutable(true);
        try {
            clientInboundChannel.send(MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders()));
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
