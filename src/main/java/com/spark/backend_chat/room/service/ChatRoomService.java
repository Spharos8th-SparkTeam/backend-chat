package com.spark.backend_chat.room.service;

import com.spark.backend_chat.common.client.ProductClient;
import com.spark.backend_chat.common.client.ProductSnapshot;
import com.spark.backend_chat.message.websocket.RoomSubscriptionCloser;
import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.dto.request.ChatRoomCreateRequest;
import com.spark.backend_chat.room.dto.response.ChatRoomCreateResponse;
import com.spark.backend_chat.room.dto.response.ChatRoomLeaveResponse;
import com.spark.backend_chat.room.dto.response.ChatRoomReadResponse;
import com.spark.backend_chat.room.dto.response.ChatRoomSummaryResponse;
import com.spark.backend_chat.room.enums.ChatRoomStatus;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import com.mongodb.client.result.UpdateResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatRoomService {

    private final ChatRoomRepository chatRoomRepository;
    private final MongoTemplate mongoTemplate;
    private final ProductClient productClient;
    private final RoomSubscriptionCloser roomSubscriptionCloser;

    public List<ChatRoomSummaryResponse> getChatRooms(UUID memberId) {
        String memberUuid = memberId.toString();

        return chatRoomRepository
                .findByParticipantsMemberUuidAndLastMessageAtNotNullOrderByLastMessageAtDesc(memberUuid)
                .stream()
                .filter((room) -> room.isActiveParticipant(memberUuid))
                .map((room) -> toSummaryResponse(ensureProductSnapshot(room), memberUuid))
                .toList();
    }

    public ChatRoomCreateResponse createChatRoom(UUID memberId, ChatRoomCreateRequest request) {
        if (memberId.equals(request.getSellerId())) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        ProductSnapshot product = productClient.getProduct(request.getProductId());
        UUID sellerId = product.sellerId();
        if (!sellerId.equals(request.getSellerId()) || sellerId.equals(memberId)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        String buyerUuid = memberId.toString();
        String sellerUuid = sellerId.toString();
        String productUuid = request.getProductId().toString();
        // buyer_left_at null(필드 없음 포함) 조회 한 번으로 재사용·레거시 보정·신규 생성을 분기한다.
        Optional<ChatRoom> roomWithNullBuyerLeftAt = chatRoomRepository
                .findFirstByProductUuidAndBuyerUuidAndBuyerLeftAtIsNullOrderByCreatedAtDesc(
                        productUuid,
                        buyerUuid
                );
        if (roomWithNullBuyerLeftAt.isPresent()) {
            ChatRoom room = roomWithNullBuyerLeftAt.get();
            if (room.isActiveParticipant(buyerUuid)) {
                return toCreateResponseIfReusable(ensureProductSnapshot(room, product), sellerUuid);
            }
            // 레거시 나간 방: partial unique 슬롯을 비우기 위해 해당 방만 보정
            markLegacyBuyerLeftAt(room, buyerUuid);
        }
        return createNewChatRoom(product, buyerUuid, sellerUuid);
    }

    public ChatRoomCreateResponse getChatRoom(UUID chatRoomId, UUID memberId) {
        ChatRoom room = chatRoomRepository.findByRoomUuid(chatRoomId.toString())
                .orElseThrow(() -> new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));
        if (!room.isActiveParticipant(memberId.toString())) {
            throw new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER);
        }
        return toCreateResponse(ensureProductSnapshot(room));
    }

    public ChatRoomLeaveResponse leaveChatRoom(UUID chatRoomId, UUID memberId) {
        String roomUuid = chatRoomId.toString();
        String memberUuid = memberId.toString();

        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));

        ChatParticipant participant = room.findParticipant(memberUuid)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER));

        // 이미 나간 경우 멱등 성공. 활성 참여자만 원자 갱신해 동시 퇴장 시 상대 left_at 보존
        if (participant.getLeftAt() == null) {
            Instant leftAt = Instant.now();
            Query query = new Query(Criteria.where("room_uuid").is(roomUuid)
                    .and("participants").elemMatch(
                            Criteria.where("member_uuid").is(memberUuid).and("left_at").isNull()
                    ));
            Update update = new Update()
                    .set("participants.$.left_at", leftAt)
                    .set("updated_at", leftAt);
            if (participant.getRole() == ParticipantRole.BUYER) {
                update.set("buyer_left_at", leftAt);
            }

            mongoTemplate.updateFirst(query, update, ChatRoom.class);
            log.info("채팅방 나가기 완료. roomUuid={}, memberUuid={}", roomUuid, memberUuid);
        }
        roomSubscriptionCloser.close(chatRoomId, memberId);

        return ChatRoomLeaveResponse.builder()
                .chatRoomId(chatRoomId)
                .left(true)
                .build();
    }

    /** 활성 unique 충돌 직후 상대 방이 퇴장해 슬롯이 비는 경우 제한 재시도 */
    private static final int MAX_ACTIVE_UNIQUE_RETRIES = 2;

    private ChatRoomCreateResponse createNewChatRoom(
            ProductSnapshot product,
            String buyerUuid,
            String sellerUuid
    ) {
        return createNewChatRoom(product, buyerUuid, sellerUuid, 0);
    }

    private ChatRoomCreateResponse createNewChatRoom(
            ProductSnapshot product,
            String buyerUuid,
            String sellerUuid,
            int activeUniqueRetry
    ) {
        Instant now = Instant.now();
        String productUuid = product.productId().toString();
        ChatRoom room = ChatRoom.builder()
                .roomUuid(UUID.randomUUID().toString())
                .productUuid(productUuid)
                .productTitle(product.title())
                .productPriceAmount(product.price())
                .productThumbnailKey(product.thumbnailFileName())
                .productSnapshotAttemptedAt(now)
                .buyerUuid(buyerUuid)
                .sellerUuid(sellerUuid)
                .status(ChatRoomStatus.OPEN)
                .participants(List.of(
                        ChatParticipant.builder()
                                .memberUuid(buyerUuid)
                                .role(ParticipantRole.BUYER)
                                .unreadCount(0)
                                .build(),
                        ChatParticipant.builder()
                                .memberUuid(sellerUuid)
                                .role(ParticipantRole.SELLER)
                                .unreadCount(0)
                                .build()
                ))
                .createdAt(now)
                .updatedAt(now)
                .build();

        try {
            ChatRoom saved = chatRoomRepository.save(room);
            log.info(
                    "채팅방 생성 완료. roomUuid={}, productUuid={}, buyerUuid={}",
                    saved.getRoomUuid(),
                    productUuid,
                    buyerUuid
            );
            return toCreateResponse(saved);
        } catch (DuplicateKeyException ex) {
            // 동시 생성: 활성 방이 있으면 재사용
            Optional<ChatRoom> active = findActiveRoomForBuyer(productUuid, buyerUuid);
            if (active.isPresent()) {
                return toCreateResponseIfReusable(
                        ensureProductSnapshot(active.get(), product),
                        sellerUuid
                );
            }
            // 충돌 직후 승자 방이 퇴장했거나 레거시 나간 방만 남은 경우 → 슬롯 비우고 제한 재시도
            chatRoomRepository
                    .findFirstByProductUuidAndBuyerUuidAndBuyerLeftAtIsNullOrderByCreatedAtDesc(
                            productUuid,
                            buyerUuid
                    )
                    .filter((existing) -> !existing.isActiveParticipant(buyerUuid))
                    .ifPresent((existing) -> markLegacyBuyerLeftAt(existing, buyerUuid));
            if (activeUniqueRetry >= MAX_ACTIVE_UNIQUE_RETRIES) {
                throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
            }
            log.info(
                    "활성 방 unique 충돌 후 재시도. productUuid={}, buyerUuid={}, retry={}",
                    productUuid,
                    buyerUuid,
                    activeUniqueRetry + 1
            );
            return createNewChatRoom(product, buyerUuid, sellerUuid, activeUniqueRetry + 1);
        }
    }

    private Optional<ChatRoom> findActiveRoomForBuyer(String productUuid, String buyerUuid) {
        return chatRoomRepository
                .findFirstByProductUuidAndBuyerUuidAndBuyerLeftAtIsNullOrderByCreatedAtDesc(productUuid, buyerUuid)
                .filter((room) -> room.isActiveParticipant(buyerUuid));
    }

    /** 레거시( buyer_left_at 미설정 ) 나간 방에 구매자 participants.left_at 을 복사한다. */
    private void markLegacyBuyerLeftAt(ChatRoom room, String buyerUuid) {
        Instant leftAt = room.findParticipant(buyerUuid)
                .map(ChatParticipant::getLeftAt)
                .orElse(null);
        if (leftAt == null) {
            return;
        }
        Instant updatedAt = Instant.now();
        Query query = new Query(Criteria.where("room_uuid").is(room.getRoomUuid())
                .and("buyer_left_at").isNull());
        Update update = new Update()
                .set("buyer_left_at", leftAt)
                .set("updated_at", updatedAt);
        mongoTemplate.updateFirst(query, update, ChatRoom.class);
    }

    private ChatRoom ensureProductSnapshot(ChatRoom room) {
        if (!needsProductSnapshotBackfill(room)) {
            return room;
        }
        try {
            UUID productId = UUID.fromString(room.getProductUuid());
            ProductSnapshot product = productClient.getProduct(productId);
            return ensureProductSnapshot(room, product);
        } catch (IllegalArgumentException ex) {
            log.warn("채팅방 상품 스냅샷 backfill 중단(잘못된 productUuid). roomUuid={}, productUuid={}",
                    room.getRoomUuid(), room.getProductUuid());
            return markProductSnapshotAttempted(room);
        } catch (BusinessException ex) {
            // 목록/조회에서 옛 방 backfill 실패 시 카드만 비우고, 시도 표시로 재조회 루프를 막는다
            if (ex.getErrorCode() == ErrorCode.PRODUCT_LOOKUP_FAILED) {
                log.warn("채팅방 상품 스냅샷 backfill 실패. roomUuid={}, productUuid={}",
                        room.getRoomUuid(), room.getProductUuid());
                return markProductSnapshotAttempted(room);
            }
            throw ex;
        }
    }

    private ChatRoom ensureProductSnapshot(ChatRoom room, ProductSnapshot product) {
        if (!needsProductSnapshotBackfill(room)) {
            return room;
        }
        Instant now = Instant.now();
        Query query = new Query(Criteria.where("room_uuid").is(room.getRoomUuid()));
        Update update = new Update()
                .set("product_title", product.title())
                .set("product_price_amount", product.price())
                .set("product_thumbnail_key", product.thumbnailFileName())
                .set("product_snapshot_attempted_at", now)
                .set("updated_at", now);
        mongoTemplate.updateFirst(query, update, ChatRoom.class);

        room.setProductTitle(product.title());
        room.setProductPriceAmount(product.price());
        room.setProductThumbnailKey(product.thumbnailFileName());
        room.setProductSnapshotAttemptedAt(now);
        room.setUpdatedAt(now);
        return room;
    }

    private ChatRoom markProductSnapshotAttempted(ChatRoom room) {
        if (room.getProductSnapshotAttemptedAt() != null) {
            return room;
        }
        Instant now = Instant.now();
        Query query = new Query(Criteria.where("room_uuid").is(room.getRoomUuid())
                .and("product_snapshot_attempted_at").isNull());
        Update update = new Update()
                .set("product_snapshot_attempted_at", now)
                .set("updated_at", now);
        mongoTemplate.updateFirst(query, update, ChatRoom.class);
        room.setProductSnapshotAttemptedAt(now);
        room.setUpdatedAt(now);
        return room;
    }

    private boolean needsProductSnapshotBackfill(ChatRoom room) {
        return !hasProductSnapshot(room) && room.getProductSnapshotAttemptedAt() == null;
    }

    private boolean hasProductSnapshot(ChatRoom room) {
        return room.getProductTitle() != null && !room.getProductTitle().isBlank()
                && room.getProductPriceAmount() != null;
    }

    private ChatRoomCreateResponse toCreateResponseIfReusable(ChatRoom room, String sellerUuid) {
        if (!room.isActiveParticipant(room.getBuyerUuid())) {
            throw new BusinessException(ErrorCode.CHAT_ROOM_ALREADY_LEFT);
        }
        // 상품 서비스 연동 전에도, 저장된 판매자와 요청 sellerId 불일치는 거절
        if (!room.getSellerUuid().equals(sellerUuid)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        return toCreateResponse(room);
    }

    private ChatRoomCreateResponse toCreateResponse(ChatRoom room) {
        return ChatRoomCreateResponse.builder()
                .chatRoomId(UUID.fromString(room.getRoomUuid()))
                .productId(parseUuidQuietly(room.getProductUuid()))
                .sellerId(UUID.fromString(room.getSellerUuid()))
                .buyerId(UUID.fromString(room.getBuyerUuid()))
                .productTitle(room.getProductTitle())
                .productPrice(room.getProductPriceAmount())
                .productThumbnailKey(room.getProductThumbnailKey())
                .build();
    }

    private ChatRoomSummaryResponse toSummaryResponse(ChatRoom room, String memberUuid) {
        String counterpartUuid = memberUuid.equals(room.getBuyerUuid())
                ? room.getSellerUuid()
                : room.getBuyerUuid();

        return ChatRoomSummaryResponse.builder()
                .chatRoomId(UUID.fromString(room.getRoomUuid()))
                .productId(parseUuidQuietly(room.getProductUuid()))
                .counterpartMemberId(UUID.fromString(counterpartUuid))
                .productTitle(room.getProductTitle())
                .productPrice(room.getProductPriceAmount())
                .productThumbnailKey(room.getProductThumbnailKey())
                .lastMessagePreview(room.getLastMessagePreview())
                .lastMessageAt(toLocalDateTime(room.getLastMessageAt()))
                .unreadCount(unreadCountOf(room, memberUuid))
                .build();
    }

    private UUID parseUuidQuietly(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public ChatRoomReadResponse markRead(UUID chatRoomId, UUID memberId) {
        String roomUuid = chatRoomId.toString();
        String memberUuid = memberId.toString();

        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));
        if (!room.isActiveParticipant(memberUuid)) {
            throw new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER);
        }

        Instant readAt = Instant.now();
        Query query = new Query(Criteria.where("room_uuid").is(roomUuid)
                .and("participants").elemMatch(
                        Criteria.where("member_uuid").is(memberUuid).and("left_at").isNull()
                ));
        Update update = new Update()
                .set("participants.$.unread_count", 0)
                .set("updated_at", readAt);
        UpdateResult result = mongoTemplate.updateFirst(query, update, ChatRoom.class);
        if (result.getMatchedCount() == 0) {
            throw new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER);
        }

        return ChatRoomReadResponse.builder()
                .chatRoomId(chatRoomId)
                .unreadCount(0)
                .build();
    }

    private int unreadCountOf(ChatRoom room, String memberUuid) {
        return room.findParticipant(memberUuid)
                .map(ChatParticipant::getUnreadCount)
                .orElse(0);
    }

    private LocalDateTime toLocalDateTime(Instant instant) {
        if (instant == null) {
            return null;
        }
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
