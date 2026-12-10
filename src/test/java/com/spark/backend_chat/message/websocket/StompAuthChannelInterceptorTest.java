package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.common.auth.AccessTokenVerifier;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StompAuthChannelInterceptorTest {

    private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    private final UUID memberId = UUID.randomUUID();
    private final UUID roomId = UUID.randomUUID();
    private ChatRoomRepository chatRoomRepository;
    private StompAuthChannelInterceptor interceptor;

    @BeforeEach
    void setUp() {
        chatRoomRepository = mock(ChatRoomRepository.class);
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("JWT_SECRET_BASE64", SECRET);
        interceptor = new StompAuthChannelInterceptor(
                new AccessTokenVerifier(environment),
                chatRoomRepository
        );
    }

    @Test
    void connect_setsMemberFromAccessToken() {
        Message<?> result = interceptor.preSend(connectMessage(accessToken()), null);

        assertThat(StompHeaderAccessor.wrap(result).getUser().getName()).isEqualTo(memberId.toString());
    }

    @Test
    void connect_rejectsMissingToken() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setLeaveMutable(true);

        assertThatThrownBy(() -> interceptor.preSend(message(accessor), null))
                .isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void subscribe_allowsActiveParticipant() {
        when(chatRoomRepository.findByRoomUuid(roomId.toString())).thenReturn(Optional.of(room()));
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId);
        accessor.setUser(() -> memberId.toString());
        accessor.setLeaveMutable(true);

        Message<?> result = interceptor.preSend(message(accessor), null);

        assertThat(result).isNotNull();
        assertThat(StompHeaderAccessor.wrap(result).getDestination())
                .isEqualTo(ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId);
    }

    @Test
    void subscribe_normalizesUppercaseRoomUuidDestination() {
        when(chatRoomRepository.findByRoomUuid(roomId.toString())).thenReturn(Optional.of(room()));
        String uppercaseDestination = ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX
                + roomId.toString().toUpperCase();
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(uppercaseDestination);
        accessor.setUser(() -> memberId.toString());
        accessor.setLeaveMutable(true);

        Message<?> result = interceptor.preSend(message(accessor), null);

        assertThat(StompHeaderAccessor.wrap(result).getDestination())
                .isEqualTo(ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId);
    }

    @Test
    void subscribe_rejectsNonParticipant() {
        when(chatRoomRepository.findByRoomUuid(roomId.toString())).thenReturn(Optional.of(room()));
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId);
        accessor.setUser(() -> UUID.randomUUID().toString());
        accessor.setLeaveMutable(true);

        assertThatThrownBy(() -> interceptor.preSend(message(accessor), null))
                .isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void send_isRejected() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setLeaveMutable(true);

        assertThatThrownBy(() -> interceptor.preSend(message(accessor), null))
                .isInstanceOf(MessageDeliveryException.class);
    }

    private Message<byte[]> connectMessage(String token) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer " + token);
        accessor.setLeaveMutable(true);
        return message(accessor);
    }

    private Message<byte[]> message(StompHeaderAccessor accessor) {
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private ChatRoom room() {
        return ChatRoom.builder()
                .roomUuid(roomId.toString())
                .participants(List.of(ChatParticipant.builder().memberUuid(memberId.toString()).build()))
                .build();
    }

    private String accessToken() {
        return Jwts.builder()
                .subject(memberId.toString())
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plus(10, ChronoUnit.MINUTES)))
                .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(SECRET)))
                .compact();
    }
}
