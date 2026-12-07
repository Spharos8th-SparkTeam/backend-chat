package com.spark.backend_chat.message.websocket;

import com.spark.backend_chat.message.dto.response.MessageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ChatMessageBroadcaster {

    public static final String ROOM_TOPIC_PREFIX = "/topic/rooms/";

    private final SimpMessagingTemplate messagingTemplate;

    public void publish(MessageResponse message) {
        messagingTemplate.convertAndSend(ROOM_TOPIC_PREFIX + message.getChatRoomId(), message);
    }
}
