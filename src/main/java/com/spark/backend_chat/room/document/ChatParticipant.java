package com.spark.backend_chat.room.document;

import com.spark.backend_chat.room.enums.ParticipantRole;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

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

    // 최근 1초 판정용 전송 시각. 잠금 설정과 같은 문서 갱신에서만 바뀐다.
    @Field("recent_send_at")
    @Builder.Default
    private List<Instant> recentSendAt = new ArrayList<>();
}
