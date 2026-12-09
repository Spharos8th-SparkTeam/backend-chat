package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

import java.security.Principal;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * {@link SessionSubscribeEvent}는 SUBSCRIBE가 인바운드 채널에 들어간 직후라
 * 브로커 registry 반영보다 먼저 올 수 있다. 등록을 확인한 뒤 참여자를 재검증하고,
 * 퇴장·비참여자면 {@link RoomSubscriptionCloser#close}로 구독을 회수한다.
 */
@Slf4j
@Component
public class RoomSubscriptionGuard {

    private final ChatRoomRepository chatRoomRepository;
    private final RoomSubscriptionCloser roomSubscriptionCloser;
    private final SimpUserRegistry userRegistry;
    private final Executor revocationExecutor;
    private final int maxAttempts;
    private final long pollMillis;

    @Autowired
    public RoomSubscriptionGuard(
            ChatRoomRepository chatRoomRepository,
            RoomSubscriptionCloser roomSubscriptionCloser,
            SimpUserRegistry userRegistry,
            @Qualifier("roomSubscriptionGuardExecutor") Executor revocationExecutor,
            @Value("${chat.websocket.subscription-revoke-max-attempts:50}") int maxAttempts,
            @Value("${chat.websocket.subscription-revoke-poll-millis:10}") long pollMillis
    ) {
        this.chatRoomRepository = chatRoomRepository;
        this.roomSubscriptionCloser = roomSubscriptionCloser;
        this.userRegistry = userRegistry;
        this.revocationExecutor = revocationExecutor;
        this.maxAttempts = maxAttempts;
        this.pollMillis = pollMillis;
    }

    /** 단위 테스트용: 호출 스레드에서 동기 재검증 */
    RoomSubscriptionGuard(
            ChatRoomRepository chatRoomRepository,
            RoomSubscriptionCloser roomSubscriptionCloser,
            SimpUserRegistry userRegistry,
            int maxAttempts,
            long pollMillis
    ) {
        this(
                chatRoomRepository,
                roomSubscriptionCloser,
                userRegistry,
                Runnable::run,
                maxAttempts,
                pollMillis
        );
    }

    @EventListener
    public void onSubscribe(SessionSubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        Principal user = accessor.getUser();
        String destination = accessor.getDestination();
        String sessionId = accessor.getSessionId();
        if (user == null || destination == null || sessionId == null) {
            return;
        }
        String roomId;
        try {
            roomId = StompAuthChannelInterceptor.roomId(destination);
        } catch (MessageDeliveryException exception) {
            return;
        }
        UUID roomUuid = UUID.fromString(roomId);
        UUID memberUuid = UUID.fromString(user.getName());
        String subscriptionId = accessor.getSubscriptionId();
        revocationExecutor.execute(() -> revokeIfNotParticipantAfterRegistration(
                memberUuid,
                roomUuid,
                sessionId,
                subscriptionId,
                destination
        ));
    }

    void revokeIfNotParticipantAfterRegistration(
            UUID memberId,
            UUID roomId,
            String sessionId,
            String subscriptionId,
            String destination
    ) {
        waitUntilRegistered(memberId.toString(), sessionId, subscriptionId, destination);
        ChatRoom room = chatRoomRepository.findByRoomUuid(roomId.toString()).orElse(null);
        if (room != null && room.isActiveParticipant(memberId.toString())) {
            return;
        }
        log.info("퇴장·비참여자 구독을 회수. memberId={}, roomId={}", memberId, roomId);
        roomSubscriptionCloser.close(roomId, memberId);
    }

    private void waitUntilRegistered(
            String memberId,
            String sessionId,
            String subscriptionId,
            String destination
    ) {
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            if (isRegistered(memberId, sessionId, subscriptionId, destination)) {
                return;
            }
            try {
                TimeUnit.MILLISECONDS.sleep(pollMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        log.debug(
                "브로커 구독 등록 대기 시간 초과. memberId={}, sessionId={}, destination={}",
                memberId,
                sessionId,
                destination
        );
    }

    private boolean isRegistered(
            String memberId,
            String sessionId,
            String subscriptionId,
            String destination
    ) {
        SimpUser user = userRegistry.getUser(memberId);
        if (user == null) {
            return false;
        }
        for (SimpSession session : user.getSessions()) {
            if (!sessionId.equals(session.getId())) {
                continue;
            }
            for (SimpSubscription subscription : session.getSubscriptions()) {
                if (!destination.equals(subscription.getDestination())) {
                    continue;
                }
                if (subscriptionId == null || subscriptionId.equals(subscription.getId())) {
                    return true;
                }
            }
        }
        return false;
    }
}
