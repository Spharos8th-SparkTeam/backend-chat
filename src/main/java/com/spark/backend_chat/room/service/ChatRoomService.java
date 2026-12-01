package com.spark.backend_chat.room.service;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.dto.request.ChatRoomCreateRequest;
import com.spark.backend_chat.room.dto.response.ChatRoomCreateResponse;
import com.spark.backend_chat.room.dto.response.ChatRoomLeaveResponse;
import com.spark.backend_chat.room.dto.response.ChatRoomSummaryResponse;
import com.spark.backend_chat.room.enums.ChatRoomStatus;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatRoomService {

    private final ChatRoomRepository chatRoomRepository;

    public List<ChatRoomSummaryResponse> getChatRooms(UUID memberId) {
        String memberUuid = memberId.toString();

        return chatRoomRepository
                .findByParticipantsMemberUuidAndLastMessageAtNotNullOrderByLastMessageAtDesc(memberUuid)
                .stream()
                .filter((room) -> room.isActiveParticipant(memberUuid))
                .map((room) -> toSummaryResponse(room, memberUuid))
                .toList();
    }

    public ChatRoomCreateResponse createChatRoom(UUID memberId, ChatRoomCreateRequest request) {
        if (memberId.equals(request.getSellerId())) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        String buyerUuid = memberId.toString();
        String sellerUuid = request.getSellerId().toString();
        String productUuid = request.getProductId().toString();

        return chatRoomRepository.findByProductUuidAndBuyerUuid(productUuid, buyerUuid)
                .map(this::toCreateResponse)
                .orElseGet(() -> createNewChatRoom(productUuid, buyerUuid, sellerUuid));
    }

    public ChatRoomLeaveResponse leaveChatRoom(UUID chatRoomId, UUID memberId) {
        String roomUuid = chatRoomId.toString();
        String memberUuid = memberId.toString();

        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));

        ChatParticipant participant = room.findParticipant(memberUuid)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_AUTHORIZED_OTHER));

        if (participant.getLeftAt() == null) {
            room.markParticipantLeft(memberUuid, Instant.now());
            chatRoomRepository.save(room);
            log.info("채팅방 나가기 완료. roomUuid={}, memberUuid={}", roomUuid, memberUuid);
        }

        return ChatRoomLeaveResponse.builder()
                .chatRoomId(chatRoomId)
                .left(true)
                .build();
    }

    private ChatRoomCreateResponse createNewChatRoom(
            String productUuid,
            String buyerUuid,
            String sellerUuid
    ) {
        Instant now = Instant.now();
        ChatRoom room = ChatRoom.builder()
                .roomUuid(UUID.randomUUID().toString())
                .productUuid(productUuid)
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
            // 동시 생성 시 unique(product, buyer) 충돌이면 기존 방 반환
            return chatRoomRepository.findByProductUuidAndBuyerUuid(productUuid, buyerUuid)
                    .map(this::toCreateResponse)
                    .orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR));
        }
    }

    private ChatRoomCreateResponse toCreateResponse(ChatRoom room) {
        return ChatRoomCreateResponse.builder()
                .chatRoomId(UUID.fromString(room.getRoomUuid()))
                .productId(UUID.fromString(room.getProductUuid()))
                .sellerId(UUID.fromString(room.getSellerUuid()))
                .buyerId(UUID.fromString(room.getBuyerUuid()))
                .build();
    }

    private ChatRoomSummaryResponse toSummaryResponse(ChatRoom room, String memberUuid) {
        String counterpartUuid = memberUuid.equals(room.getBuyerUuid())
                ? room.getSellerUuid()
                : room.getBuyerUuid();

        return ChatRoomSummaryResponse.builder()
                .chatRoomId(UUID.fromString(room.getRoomUuid()))
                .productId(UUID.fromString(room.getProductUuid()))
                .counterpartMemberId(UUID.fromString(counterpartUuid))
                .lastMessagePreview(room.getLastMessagePreview())
                .lastMessageAt(toLocalDateTime(room.getLastMessageAt()))
                .build();
    }

    private LocalDateTime toLocalDateTime(Instant instant) {
        if (instant == null) {
            return null;
        }
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
