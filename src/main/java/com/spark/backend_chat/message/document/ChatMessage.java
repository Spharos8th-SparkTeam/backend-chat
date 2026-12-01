package com.spark.backend_chat.message.document;

import com.spark.backend_chat.message.enums.MessageType;
import com.spark.backend_chat.message.enums.SenderRole;
import com.spark.backend_chat.message.enums.SystemCode;
import com.spark.backend_chat.message.enums.WarningCode;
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
@Document(collection = "messages")
public class ChatMessage {

    @Id
    private String id;

    @Field("message_uuid")
    private String messageUuid;

    @Field("room_uuid")
    private String roomUuid;

    @Field("sender_uuid")
    private String senderUuid;

    @Field("sender_role")
    private SenderRole senderRole;

    @Field("message_type")
    private MessageType messageType;

    @Field("system_code")
    private SystemCode systemCode;

    // 구매 서비스 거래 UUID (시스템 메시지 카드 식별)
    @Field("purchase_uuid")
    private String purchaseUuid;

    @Field("body")
    private String body;

    @Field("media")
    @Builder.Default
    private List<MessageMedia> media = new ArrayList<>();

    @Field("warning_code")
    private WarningCode warningCode;

    @Field("translations")
    @Builder.Default
    private List<MessageTranslation> translations = new ArrayList<>();

    @Field("created_at")
    private Instant createdAt;
}
