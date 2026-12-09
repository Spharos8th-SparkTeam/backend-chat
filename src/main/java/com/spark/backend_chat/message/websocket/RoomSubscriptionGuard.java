package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

import java.security.Principal;
import java.util.UUID;

/**
 * SUBSCRIBE 권한 검사와 구독 등록 사이에 방 나가기가 끼면,
 * {@link RoomSubscriptionCloser#close}만으로는 늦게 등록된 구독이 남을 수 있다.
 * 구독이 registry에 오른 뒤 참여자 여부를 다시 확인해 권한을 회수한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RoomSubscriptionGuard {

    private final ChatRoomRepository chatRoomRepository;
    private final RoomSubscriptionCloser roomSubscriptionCloser;

    @EventListener
    public void onSubscribe(SessionSubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        Principal user = accessor.getUser();
        String destination = accessor.getDestination();
        if (user == null || destination == null) {
            return;
        }
        String roomId;
        try {
            roomId = StompAuthChannelInterceptor.roomId(destination);
        } catch (MessageDeliveryException exception) {
            return;
        }
        ChatRoom room = chatRoomRepository.findByRoomUuid(roomId).orElse(null);
        if (room != null && room.isActiveParticipant(user.getName())) {
            return;
        }
        log.info("퇴장·비참여자 구독을 회수. memberId={}, roomId={}", user.getName(), roomId);
        roomSubscriptionCloser.close(UUID.fromString(roomId), UUID.fromString(user.getName()));
    }
}
