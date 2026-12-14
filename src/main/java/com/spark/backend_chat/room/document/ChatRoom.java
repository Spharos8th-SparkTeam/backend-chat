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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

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

    @Field("product_title")
    private String productTitle;

    @Field("product_price_amount")
    private BigDecimal productPriceAmount;

    @Field("product_thumbnail_key")
    private String productThumbnailKey;

    /**
     * 상품 스냅샷 backfill을 한 번이라도 시도한 시각.
     * 실패(삭제된 상품 등)여도 남겨 목록/상세마다 상품 API를 다시 치지 않는다.
     */
    @Field("product_snapshot_attempted_at")
    private Instant productSnapshotAttemptedAt;

    @Field("buyer_uuid")
    private String buyerUuid;

    /**
     * 구매자가 이 방에서 나간 시각. null이면 활성(같은 product+buyer unique 대상).
     * 나간 뒤 새 방 생성 시 이전 방은 이 필드로 unique에서 빠진다.
     */
    @Field("buyer_left_at")
    private Instant buyerLeftAt;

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

    public Optional<ChatParticipant> findParticipant(String memberUuid) {
        return participants.stream()
                .filter((participant) -> participant.getMemberUuid().equals(memberUuid))
                .findFirst();
    }

    public boolean isActiveParticipant(String memberUuid) {
        return findParticipant(memberUuid)
                .map((participant) -> participant.getLeftAt() == null)
                .orElse(false);
    }

    // 영구 soft leave: left_at 만 채우고 문서는 유지
    public void markParticipantLeft(String memberUuid, Instant leftAt) {
        ChatParticipant participant = findParticipant(memberUuid)
                .orElseThrow(() -> new IllegalArgumentException("participant not found"));
        if (participant.getLeftAt() == null) {
            participant.setLeftAt(leftAt);
            this.updatedAt = leftAt;
        }
    }
}
