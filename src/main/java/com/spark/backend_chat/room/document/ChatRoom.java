package com.spark.backend_chat.room.document;

import com.spark.backend_chat.room.enums.ChatRoomStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "chat_room")
public class ChatRoom {

    @Id
    private String id;

    @Field("room_uuid")
    private String roomUuid;

    @Field("product_uuid")
    private String productUuid;

    @Field("buyer_uuid")
    private String buyerUuid;

    @Field("seller_uuid")
    private String sellerUuid;

    @Field("status")
    private ChatRoomStatus status;

    @Field("last_message_at")
    private Instant lastMessageAt;

    @Field("last_message_preview")
    private String lastMessagePreview;

    @Field("participants")
    @Builder.Default
    private List<ChatParticipant> participants = new ArrayList<>();

    @Field("created_at")
    private Instant createdAt;

    @Field("updated_at")
    private Instant updatedAt;
}
