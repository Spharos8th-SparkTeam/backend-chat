package com.spark.backend_chat.room.document;

import com.spark.backend_chat.room.enums.ParticipantRole;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.Instant;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatParticipant {

    @Field("member_uuid")
    private String memberUuid;

    @Field("role")
    private ParticipantRole role;

    @Field("left_at")
    private Instant leftAt;

    @Field("unread_count")
    private int unreadCount;

    @Field("send_locked_until")
    private Instant sendLockedUntil;
}
