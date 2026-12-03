package com.spark.backend_chat.room.dto.response;

import lombok.Builder;
import lombok.Getter;

import java.util.UUID;

@Getter
@Builder
public class ChatRoomReadResponse {

    private UUID chatRoomId;
    private int unreadCount;
}
