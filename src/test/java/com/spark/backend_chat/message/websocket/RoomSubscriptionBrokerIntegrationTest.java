package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.enums.ChatRoomStatus;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import com.spark.backend_chat.room.service.ChatRoomService;
import com.spark.backend_chat.support.MongoTestSupport;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 simple broker + STOMP 세션으로, 퇴장 후 publish 가 해당 세션에 전달되지 않는지 검증한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RoomSubscriptionBrokerIntegrationTest extends MongoTestSupport {

    private static final String JWT_SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    @LocalServerPort
    private int port;

    @Autowired
    private ChatRoomRepository chatRoomRepository;

    @Autowired
    private ChatRoomService chatRoomService;

    @Autowired
    private SimpMessagingTemplate messagingTemplate;

    @Autowired
    private SimpUserRegistry userRegistry;

    private String roomUuid;
    private StompSession stompSession;

    @AfterEach
    void cleanUp() throws Exception {
        if (stompSession != null && stompSession.isConnected()) {
            stompSession.disconnect();
        }
        if (roomUuid != null) {
            chatRoomRepository.findByRoomUuid(roomUuid).ifPresent(chatRoomRepository::delete);
        }
    }

    @Test
    void afterLeave_sessionDoesNotReceivePublishedMessage() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        ChatRoom room = saveRoom(buyerId, sellerId);
        roomUuid = room.getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        String destination = ChatMessageBroadcaster.ROOM_TOPIC_PREFIX + roomId;

        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        stompSession = connect(buyerId);
        subscribe(stompSession, destination, received);
        awaitSubscription(buyerId.toString(), destination);

        // 구독이 살아 있는지 확인
        messagingTemplate.convertAndSend(destination, "before-leave");
        assertThat(received.poll(3, TimeUnit.SECONDS)).isEqualTo("before-leave");

        chatRoomService.leaveChatRoom(roomId, buyerId);
        awaitNoSubscription(buyerId.toString(), destination);

        messagingTemplate.convertAndSend(destination, "after-leave");
        assertThat(received.poll(700, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void leaveBeforeBrokerRegistrationSettles_sessionDoesNotReceivePublishedMessage() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        ChatRoom room = saveRoom(buyerId, sellerId);
        roomUuid = room.getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);
        String destination = ChatMessageBroadcaster.ROOM_TOPIC_PREFIX + roomId;

        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        stompSession = connect(buyerId);
        // receipt 대기 없이 구독 직후 퇴장 → auth 통과와 registry 등록 사이 레이스
        stompSession.subscribe(destination, frameHandler(received));
        chatRoomService.leaveChatRoom(roomId, buyerId);

        // Guard가 브로커 등록을 기다린 뒤 회수할 시간을 준다
        awaitNoSubscription(buyerId.toString(), destination);
        Thread.sleep(200);

        messagingTemplate.convertAndSend(destination, "after-race-leave");
        assertThat(received.poll(700, TimeUnit.MILLISECONDS)).isNull();
    }

    private StompSession connect(UUID memberId) throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new StringMessageConverter());
        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add("Authorization", "Bearer " + accessToken(memberId));
        return client
                .connectAsync(
                        "ws://localhost:" + port + "/ws",
                        new WebSocketHttpHeaders(),
                        connectHeaders,
                        new StompSessionHandlerAdapter() {
                        }
                )
                .get(5, TimeUnit.SECONDS);
    }

    private static void subscribe(StompSession session, String destination, BlockingQueue<String> received)
            throws Exception {
        StompSession.Subscription subscription = session.subscribe(destination, frameHandler(received));
        assertThat(subscription).isNotNull();
    }

    private static StompFrameHandler frameHandler(BlockingQueue<String> received) {
        return new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return String.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                received.offer(payload == null ? "" : payload.toString());
            }
        };
    }

    private void awaitSubscription(String memberId, String destination) throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            if (hasRoomSubscription(memberId, destination)) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("구독이 registry에 등록되지 않았습니다: " + destination);
    }

    private void awaitNoSubscription(String memberId, String destination) throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            if (!hasRoomSubscription(memberId, destination)) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("구독이 해제되지 않았습니다: " + destination);
    }

    private boolean hasRoomSubscription(String memberId, String destination) {
        SimpUser user = userRegistry.getUser(memberId);
        if (user == null) {
            return false;
        }
        for (SimpSession session : user.getSessions()) {
            for (SimpSubscription subscription : session.getSubscriptions()) {
                if (destination.equals(subscription.getDestination())) {
                    return true;
                }
            }
        }
        return false;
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

    private static String accessToken(UUID memberId) {
        return Jwts.builder()
                .subject(memberId.toString())
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plus(10, ChronoUnit.MINUTES)))
                .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(JWT_SECRET)))
                .compact();
    }
}
