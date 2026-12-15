package com.spark.backend_chat.room;

import com.spark.backend_chat.common.client.ProductClient;
import com.spark.backend_chat.common.client.ProductSnapshot;
import com.spark.backend_chat.message.websocket.RoomSubscriptionCloser;
import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.room.dto.response.ChatRoomCreateResponse;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.dto.request.ChatRoomCreateRequest;
import com.spark.backend_chat.room.enums.ChatRoomStatus;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import com.spark.backend_chat.room.service.ChatRoomService;
import com.spark.backend_chat.support.MongoTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.dao.DuplicateKeyException;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
class ChatRoomServiceReviewFixTest extends MongoTestSupport {

    @Autowired
    private ChatRoomService chatRoomService;

    @MockitoSpyBean
    private ChatRoomRepository chatRoomRepository;

    @MockitoBean
    private ProductClient productClient;

    @MockitoSpyBean
    private RoomSubscriptionCloser roomSubscriptionCloser;

    @Autowired
    private MongoTemplate mongoTemplate;

    private UUID buyerId;
    private UUID sellerId;
    private UUID productId;
    private UUID roomId;

    @BeforeEach
    void ensureActiveRoomPartialUniqueIndex() {
        try {
            mongoTemplate.indexOps(ChatRoom.class).dropIndex("uk_room_product_buyer");
        } catch (Exception ignored) {
            // 레거시 전체 unique가 없으면 무시
        }
        mongoTemplate.indexOps(ChatRoom.class).ensureIndex(
                new Index()
                        .on("product_uuid", Sort.Direction.ASC)
                        .on("buyer_uuid", Sort.Direction.ASC)
                        .unique()
                        .named("uk_room_product_buyer_active")
                        .partial(PartialIndexFilter.of(Criteria.where("buyer_left_at").isNull()))
        );
    }

    @AfterEach
    void cleanUp() {
        if (buyerId != null && productId != null) {
            chatRoomRepository.findByProductUuidAndBuyerUuid(productId.toString(), buyerId.toString())
                    .forEach(chatRoomRepository::delete);
        }
    }

    @Test
    void createChatRoom_storesRoomWhenSellerMatches() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        stubProduct(productId, sellerId, "테스트 상품", "10000", "thumb.jpg");

        ChatRoomCreateResponse created = chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId));

        assertThat(created.getBuyerId()).isEqualTo(buyerId);
        assertThat(created.getSellerId()).isEqualTo(sellerId);
        assertThat(created.getProductId()).isEqualTo(productId);
        assertThat(created.getProductTitle()).isEqualTo("테스트 상품");
        assertThat(created.getProductPrice()).isEqualByComparingTo("10000");
        assertThat(created.getProductThumbnailKey()).isEqualTo("thumb.jpg");
        ChatRoom saved = chatRoomRepository.findByRoomUuid(created.getChatRoomId().toString()).orElseThrow();
        assertThat(saved.getProductTitle()).isEqualTo("테스트 상품");
        assertThat(saved.getProductPriceAmount()).isEqualByComparingTo("10000");
        assertThat(saved.getProductThumbnailKey()).isEqualTo("thumb.jpg");
    }

    @Test
    void createChatRoom_reusesExistingRoom() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        stubProduct(productId, sellerId, "재사용 상품", "2000", null);

        ChatRoomCreateResponse first = chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId));
        ChatRoomCreateResponse second = chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId));

        assertThat(second.getChatRoomId()).isEqualTo(first.getChatRoomId());
        assertThat(second.getProductTitle()).isEqualTo("재사용 상품");
    }

    @Test
    void createChatRoom_rejectsSellerMismatch() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        stubProduct(productId, UUID.randomUUID(), "불일치", "1", null);

        assertThatThrownBy(() -> chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId)))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
        assertThat(chatRoomRepository.findByProductUuidAndBuyerUuid(productId.toString(), buyerId.toString())).isEmpty();
    }

    @Test
    void createChatRoom_rejectsSelfChat() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = buyerId;
        productId = UUID.randomUUID();

        assertThatThrownBy(() -> chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId)))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    void createChatRoom_rejectsWhenProductLookupFails() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        when(productClient.getProduct(productId)).thenThrow(new BusinessException(ErrorCode.PRODUCT_LOOKUP_FAILED));

        assertThatThrownBy(() -> chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId)))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.PRODUCT_LOOKUP_FAILED);
        assertThat(chatRoomRepository.findByProductUuidAndBuyerUuid(productId.toString(), buyerId.toString())).isEmpty();
    }

    @Test
    void createChatRoom_createsNewRoomAfterBuyerLeft() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        stubProduct(productId, sellerId, "나간 방", "3000", "a.png");
        ChatRoomCreateResponse created = chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId));
        chatRoomService.leaveChatRoom(created.getChatRoomId(), buyerId);

        ChatRoomCreateResponse recreated = chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId));

        assertThat(recreated.getChatRoomId()).isNotEqualTo(created.getChatRoomId());
        assertThat(recreated.getProductId()).isEqualTo(productId);
        ChatRoom left = chatRoomRepository.findByRoomUuid(created.getChatRoomId().toString()).orElseThrow();
        assertThat(left.getBuyerLeftAt()).isNotNull();
        ChatRoom active = chatRoomRepository.findByRoomUuid(recreated.getChatRoomId().toString()).orElseThrow();
        assertThat(active.getBuyerLeftAt()).isNull();
        assertThat(active.isActiveParticipant(buyerId.toString())).isTrue();
    }

    @Test
    void createChatRoom_legacyLeftRoom_preservesParticipantLeftAt() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        Instant leftAt = Instant.parse("2024-06-01T12:00:00Z");
        UUID legacyRoomId = seedLegacyLeftRoomWithoutBuyerLeftAt(buyerId, sellerId, productId, leftAt);
        stubProduct(productId, sellerId, "레거시 나감", "3100", null);

        ChatRoomCreateResponse recreated = chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId));

        assertThat(recreated.getChatRoomId()).isNotEqualTo(legacyRoomId);
        ChatRoom legacy = chatRoomRepository.findByRoomUuid(legacyRoomId.toString()).orElseThrow();
        assertThat(legacy.getBuyerLeftAt()).isEqualTo(leftAt);
        assertThat(chatRoomRepository.findByProductUuidAndBuyerUuid(productId.toString(), buyerId.toString()))
                .filteredOn((room) -> room.getBuyerLeftAt() == null)
                .hasSize(1)
                .first()
                .extracting(ChatRoom::getRoomUuid)
                .isEqualTo(recreated.getChatRoomId().toString());
    }

    @Test
    void createChatRoom_concurrentCreates_returnSameActiveRoomId() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        stubProduct(productId, sellerId, "동시 생성", "3200", null);

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<UUID>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId)).getChatRoomId();
            }));
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        List<UUID> roomIds = new ArrayList<>();
        for (Future<UUID> future : futures) {
            roomIds.add(future.get(15, TimeUnit.SECONDS));
        }
        pool.shutdown();

        assertThat(roomIds).isNotEmpty();
        UUID expected = roomIds.get(0);
        assertThat(roomIds).containsOnly(expected);
        assertThat(chatRoomRepository.findByProductUuidAndBuyerUuid(productId.toString(), buyerId.toString()))
                .filteredOn((room) -> room.getBuyerLeftAt() == null)
                .hasSize(1)
                .first()
                .extracting(ChatRoom::getRoomUuid)
                .isEqualTo(expected.toString());
    }

    @Test
    void createChatRoom_duplicateKeyThenWinnerLeft_retriesCreate() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        stubProduct(productId, sellerId, "충돌 후 퇴장", "3300", null);
        ChatRoomCreateResponse winner = chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId));
        String winnerRoomUuid = winner.getChatRoomId().toString();
        String buyerUuid = buyerId.toString();

        AtomicInteger saveCalls = new AtomicInteger();
        AtomicBoolean leftOnLookup = new AtomicBoolean(false);
        AtomicInteger findCalls = new AtomicInteger();

        doAnswer((invocation) -> {
            if (saveCalls.getAndIncrement() == 0) {
                throw new DuplicateKeyException("simulated active unique conflict");
            }
            // Spring Data repository spy 는 callRealMethod 불가 → mongoTemplate 저장
            ChatRoom toSave = invocation.getArgument(0);
            return mongoTemplate.save(toSave);
        }).when(chatRoomRepository).save(any(ChatRoom.class));

        doAnswer((invocation) -> {
            int call = findCalls.getAndIncrement();
            if (call == 0) {
                // 생성 진입 시 동시 요청처럼 활성 방 없음으로 보고 insert 경로로 간다.
                return Optional.empty();
            }
            if (call == 1 && leftOnLookup.compareAndSet(false, true)) {
                // Dup 직후 재조회 전에 승자 방 퇴장 → 활성 방 없음 (서비스 재진입 없이 DB만 갱신)
                Instant leftAt = Instant.now();
                mongoTemplate.updateFirst(
                        Query.query(Criteria.where("room_uuid").is(winnerRoomUuid)
                                .and("participants.member_uuid").is(buyerUuid)),
                        new Update()
                                .set("participants.$.left_at", leftAt)
                                .set("buyer_left_at", leftAt)
                                .set("updated_at", leftAt),
                        ChatRoom.class
                );
            }
            // Spring Data 파생 쿼리는 spy callRealMethod 불가 → mongoTemplate으로 동일 조건 조회
            ChatRoom found = mongoTemplate.findOne(
                    Query.query(Criteria.where("product_uuid").is(productId.toString())
                            .and("buyer_uuid").is(buyerUuid)
                            .and("buyer_left_at").isNull())
                            .with(Sort.by(Sort.Direction.DESC, "created_at")),
                    ChatRoom.class
            );
            return Optional.ofNullable(found);
        }).when(chatRoomRepository)
                .findFirstByProductUuidAndBuyerUuidAndBuyerLeftAtIsNullOrderByCreatedAtDesc(
                        anyString(),
                        anyString()
                );

        ChatRoomCreateResponse retried = chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId));

        assertThat(retried.getChatRoomId()).isNotEqualTo(winner.getChatRoomId());
        ChatRoom left = chatRoomRepository.findByRoomUuid(winnerRoomUuid).orElseThrow();
        assertThat(left.getBuyerLeftAt()).isNotNull();
        assertThat(saveCalls.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void leaveClosesRoomSubscriptions() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        stubProduct(productId, sellerId, "구독 닫기", "4000", null);
        ChatRoomCreateResponse created = chatRoomService.createChatRoom(buyerId, createRequest(productId, sellerId));

        chatRoomService.leaveChatRoom(created.getChatRoomId(), buyerId);

        verify(roomSubscriptionCloser).close(created.getChatRoomId(), buyerId);
    }

    @Test
    void getChatRoom_backfillsMissingProductSnapshot() {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        roomId = seedOpenRoom(buyerId, sellerId, productId);
        stubProduct(productId, sellerId, "백필 상품", "5500", "backfill.jpg");

        ChatRoomCreateResponse response = chatRoomService.getChatRoom(roomId, buyerId);

        assertThat(response.getProductTitle()).isEqualTo("백필 상품");
        assertThat(response.getProductPrice()).isEqualByComparingTo("5500");
        assertThat(response.getProductThumbnailKey()).isEqualTo("backfill.jpg");
        ChatRoom saved = chatRoomRepository.findByRoomUuid(roomId.toString()).orElseThrow();
        assertThat(saved.getProductTitle()).isEqualTo("백필 상품");
        assertThat(saved.getProductSnapshotAttemptedAt()).isNotNull();
    }

    @Test
    void getChatRooms_backfillsMissingProductSnapshot() {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        roomId = seedOpenRoomWithMessage(buyerId, sellerId, productId);
        stubProduct(productId, sellerId, "목록 백필", "7700", "list.jpg");

        var rooms = chatRoomService.getChatRooms(buyerId);

        assertThat(rooms).hasSize(1);
        assertThat(rooms.get(0).getProductTitle()).isEqualTo("목록 백필");
        assertThat(rooms.get(0).getProductPrice()).isEqualByComparingTo("7700");
        assertThat(rooms.get(0).getProductThumbnailKey()).isEqualTo("list.jpg");
        verify(productClient, times(1)).getProduct(productId);
        ChatRoom saved = chatRoomRepository.findByRoomUuid(roomId.toString()).orElseThrow();
        assertThat(saved.getProductTitle()).isEqualTo("목록 백필");
        assertThat(saved.getProductSnapshotAttemptedAt()).isNotNull();
    }

    @Test
    void getChatRoom_backfillFailure_keepsRoomAndDoesNotRetry() {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        roomId = seedOpenRoom(buyerId, sellerId, productId);
        when(productClient.getProduct(productId)).thenThrow(new BusinessException(ErrorCode.PRODUCT_LOOKUP_FAILED));

        ChatRoomCreateResponse first = chatRoomService.getChatRoom(roomId, buyerId);
        ChatRoomCreateResponse second = chatRoomService.getChatRoom(roomId, buyerId);

        assertThat(first.getChatRoomId()).isEqualTo(roomId);
        assertThat(first.getProductTitle()).isNull();
        assertThat(first.getProductPrice()).isNull();
        assertThat(second.getProductTitle()).isNull();
        verify(productClient, times(1)).getProduct(productId);
        ChatRoom saved = chatRoomRepository.findByRoomUuid(roomId.toString()).orElseThrow();
        assertThat(saved.getProductSnapshotAttemptedAt()).isNotNull();
        assertThat(saved.getProductTitle()).isNull();
    }

    @Test
    void getChatRoom_invalidProductUuid_marksAttemptedWithoutFailing() {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        roomId = seedOpenRoom(buyerId, sellerId, productId);
        mongoTemplate.updateFirst(
                Query.query(Criteria.where("room_uuid").is(roomId.toString())),
                new Update().set("product_uuid", "not-a-uuid"),
                ChatRoom.class
        );

        ChatRoomCreateResponse response = chatRoomService.getChatRoom(roomId, buyerId);
        chatRoomService.getChatRoom(roomId, buyerId);

        assertThat(response.getChatRoomId()).isEqualTo(roomId);
        assertThat(response.getProductId()).isNull();
        assertThat(response.getProductTitle()).isNull();
        verify(productClient, times(0)).getProduct(org.mockito.ArgumentMatchers.any());
        ChatRoom saved = chatRoomRepository.findByRoomUuid(roomId.toString()).orElseThrow();
        assertThat(saved.getProductSnapshotAttemptedAt()).isNotNull();
    }

    @Test
    void concurrentLeave_keepsBothLeftAt() throws Exception {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        roomId = seedOpenRoom(buyerId, sellerId, productId);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);

        pool.submit(() -> {
            ready.countDown();
            start.await();
            chatRoomService.leaveChatRoom(roomId, buyerId);
            done.countDown();
            return null;
        });
        pool.submit(() -> {
            ready.countDown();
            start.await();
            chatRoomService.leaveChatRoom(roomId, sellerId);
            done.countDown();
            return null;
        });

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        pool.shutdown();

        ChatRoom room = chatRoomRepository.findByRoomUuid(roomId.toString()).orElseThrow();
        assertThat(room.findParticipant(buyerId.toString())).isPresent()
                .get()
                .extracting((participant) -> participant.getLeftAt())
                .isNotNull();
        assertThat(room.findParticipant(sellerId.toString())).isPresent()
                .get()
                .extracting((participant) -> participant.getLeftAt())
                .isNotNull();
    }

    @Test
    void markRead_repeatOnActiveParticipant_succeeds() {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        roomId = seedOpenRoom(buyerId, sellerId, productId);

        assertThat(chatRoomService.markRead(roomId, buyerId).getUnreadCount()).isZero();
        assertThat(chatRoomService.markRead(roomId, buyerId).getUnreadCount()).isZero();
    }

    @Test
    void markRead_leftBeforeUpdate_fails() {
        buyerId = UUID.randomUUID();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        roomId = seedOpenRoom(buyerId, sellerId, productId);
        String roomUuid = roomId.toString();

        doAnswer((invocation) -> {
            ChatRoom found = mongoTemplate.findOne(
                    Query.query(Criteria.where("room_uuid").is(roomUuid)),
                    ChatRoom.class
            );
            mongoTemplate.updateFirst(
                    Query.query(Criteria.where("room_uuid").is(roomUuid)
                            .and("participants.member_uuid").is(buyerId.toString())),
                    new Update().set("participants.$.left_at", Instant.now()),
                    ChatRoom.class
            );
            return Optional.ofNullable(found);
        }).when(chatRoomRepository).findByRoomUuid(roomUuid);

        assertThatThrownBy(() -> chatRoomService.markRead(roomId, buyerId))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_AUTHORIZED_OTHER);
    }

    private UUID seedOpenRoom(UUID buyerId, UUID sellerId, UUID productId) {
        return seedOpenRoom(buyerId, sellerId, productId, false);
    }

    private UUID seedOpenRoomWithMessage(UUID buyerId, UUID sellerId, UUID productId) {
        return seedOpenRoom(buyerId, sellerId, productId, true);
    }

    private UUID seedOpenRoom(UUID buyerId, UUID sellerId, UUID productId, boolean withLastMessage) {
        Instant now = Instant.now();
        UUID roomUuid = UUID.randomUUID();
        ChatRoom.ChatRoomBuilder builder = ChatRoom.builder()
                .roomUuid(roomUuid.toString())
                .productUuid(productId.toString())
                .buyerUuid(buyerId.toString())
                .sellerUuid(sellerId.toString())
                .status(ChatRoomStatus.OPEN)
                .participants(List.of(
                        ChatParticipant.builder()
                                .memberUuid(buyerId.toString())
                                .role(ParticipantRole.BUYER)
                                .unreadCount(0)
                                .build(),
                        ChatParticipant.builder()
                                .memberUuid(sellerId.toString())
                                .role(ParticipantRole.SELLER)
                                .unreadCount(0)
                                .build()
                ))
                .createdAt(now)
                .updatedAt(now);
        if (withLastMessage) {
            builder.lastMessageAt(now).lastMessagePreview("hi");
        }
        chatRoomRepository.save(builder.build());
        return roomUuid;
    }

    /** buyer_left_at 미설정 + 구매자 left_at 만 있는 레거시 나간 방 */
    private UUID seedLegacyLeftRoomWithoutBuyerLeftAt(
            UUID buyerId,
            UUID sellerId,
            UUID productId,
            Instant buyerLeftAt
    ) {
        Instant created = buyerLeftAt.minusSeconds(3600);
        UUID roomUuid = UUID.randomUUID();
        chatRoomRepository.save(ChatRoom.builder()
                .roomUuid(roomUuid.toString())
                .productUuid(productId.toString())
                .buyerUuid(buyerId.toString())
                .sellerUuid(sellerId.toString())
                .status(ChatRoomStatus.OPEN)
                .participants(List.of(
                        ChatParticipant.builder()
                                .memberUuid(buyerId.toString())
                                .role(ParticipantRole.BUYER)
                                .unreadCount(0)
                                .leftAt(buyerLeftAt)
                                .build(),
                        ChatParticipant.builder()
                                .memberUuid(sellerId.toString())
                                .role(ParticipantRole.SELLER)
                                .unreadCount(0)
                                .build()
                ))
                .createdAt(created)
                .updatedAt(buyerLeftAt)
                .build());
        return roomUuid;
    }

    private void stubProduct(
            UUID productId,
            UUID sellerId,
            String title,
            String price,
            String thumbnailFileName
    ) {
        when(productClient.getProduct(productId)).thenReturn(new ProductSnapshot(
                productId,
                title,
                new BigDecimal(price),
                sellerId,
                "ON_SALE",
                thumbnailFileName
        ));
    }

    private ChatRoomCreateRequest createRequest(UUID productId, UUID sellerId) throws Exception {
        ChatRoomCreateRequest request = new ChatRoomCreateRequest();
        setField(request, "productId", productId);
        setField(request, "sellerId", sellerId);
        return request;
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
