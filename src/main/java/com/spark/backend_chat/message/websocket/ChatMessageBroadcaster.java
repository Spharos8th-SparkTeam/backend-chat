package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.message.dto.response.MessageResponse;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatMessageBroadcaster {

    /** 클라이언트가 SUBSCRIBE 하는 경로 */
    public static final String ROOM_USER_SUBSCRIBE_PREFIX = "/user/queue/rooms/";

    /** convertAndSendToUser 에 넘기는 경로 (/user 는 프레임워크가 붙인다) */
    public static final String ROOM_QUEUE_PREFIX = "/queue/rooms/";

    private final SimpMessagingTemplate messagingTemplate;
    private final ChatRoomRepository chatRoomRepository;

    public void publish(MessageResponse message) {
        String roomId = message.getChatRoomId().toString();
        ChatRoom room = chatRoomRepository.findByRoomUuid(roomId).orElse(null);
        if (room == null) {
            log.warn("푸시 대상 채팅방을 찾지 못함. roomId={}", roomId);
            return;
        }
        String destination = ROOM_QUEUE_PREFIX + roomId;
        for (ChatParticipant participant : room.getParticipants()) {
            if (participant.getLeftAt() != null) {
                continue;
            }
            messagingTemplate.convertAndSendToUser(participant.getMemberUuid(), destination, message);
        }
    }
}
