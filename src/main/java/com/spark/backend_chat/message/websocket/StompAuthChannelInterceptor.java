package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.common.auth.AccessTokenVerifier;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private static final String BEARER_PREFIX = "Bearer ";

    private final AccessTokenVerifier accessTokenVerifier;
    private final ChatRoomRepository chatRoomRepository;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();
        if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
            accessor.setUser(new MemberPrincipal(memberId(accessor)));
            return message;
        }
        if (command == StompCommand.SEND) {
            throw new MessageDeliveryException("메시지 전송은 REST API를 사용합니다");
        }
        if (command == StompCommand.SUBSCRIBE) {
            normalizeAndRequireParticipant(accessor);
        }
        return message;
    }

    private UUID memberId(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            throw new MessageDeliveryException("인증이 필요합니다");
        }
        try {
            return accessTokenVerifier.verify(header.substring(BEARER_PREFIX.length()).trim());
        } catch (AccessTokenVerifier.InvalidAccessTokenException exception) {
            throw new MessageDeliveryException("인증이 필요합니다");
        }
    }

    private void normalizeAndRequireParticipant(StompHeaderAccessor accessor) {
        Principal user = accessor.getUser();
        if (user == null) {
            throw new MessageDeliveryException("인증이 필요합니다");
        }
        String roomId = roomId(accessor.getDestination());
        // 발행 경로와 동일하게 소문자 UUID로 브로커에 등록한다
        accessor.setDestination(ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX + roomId);
        ChatRoom room = chatRoomRepository.findByRoomUuid(roomId)
                .orElseThrow(() -> new MessageDeliveryException("채팅방을 찾을 수 없습니다"));
        if (!room.isActiveParticipant(user.getName())) {
            throw new MessageDeliveryException("권한이 없습니다");
        }
    }

    static String roomId(String destination) {
        if (destination == null || !destination.startsWith(ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX)) {
            throw new MessageDeliveryException("구독 경로가 올바르지 않습니다");
        }
        String roomId = destination.substring(ChatMessageBroadcaster.ROOM_USER_SUBSCRIBE_PREFIX.length());
        try {
            return UUID.fromString(roomId).toString();
        } catch (IllegalArgumentException exception) {
            throw new MessageDeliveryException("구독 경로가 올바르지 않습니다");
        }
    }

    private record MemberPrincipal(UUID memberId) implements Principal {
        @Override
        public String getName() {
            return memberId.toString();
        }
    }
}
