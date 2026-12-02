package com.spark.backend_chat.message;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.message.dto.request.MessageSendRequest;
import com.spark.backend_chat.message.repository.MessageRepository;
import com.spark.backend_chat.message.service.MessageService;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.enums.ChatRoomStatus;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import com.spark.backend_chat.room.service.ChatRoomService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "MONGODB_URI=mongodb://localhost:27017/respark_chat",
        "SERVER_PORT=0"
})
class MessageServiceTest {

    @Autowired
    private MessageService messageService;

    @Autowired
    private ChatRoomService chatRoomService;

    @Autowired
    private ChatRoomRepository chatRoomRepository;

    @Autowired
    private MessageRepository messageRepository;

    private String roomUuid;

    @AfterEach
    void cleanUp() {
        if (roomUuid != null) {
            messageRepository.deleteByRoomUuid(roomUuid);
            chatRoomRepository.findByRoomUuid(roomUuid).ifPresent(chatRoomRepository::delete);
        }
    }

    @Test
    void sendAndList_visibleToParticipantAndRoomList() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);

        messageService.sendMessage(roomId, buyerId, request("안녕하세요", List.of()));

        assertThat(messageService.getMessages(roomId, sellerId))
                .hasSize(1)
                .first()
                .extracting((message) -> message.getContent())
                .isEqualTo("안녕하세요");
        assertThat(chatRoomService.getChatRooms(sellerId))
                .hasSize(1)
                .first()
                .extracting((room) -> room.getLastMessagePreview())
                .isEqualTo("안녕하세요");
        assertThatThrownBy(() -> messageService.getMessages(roomId, UUID.randomUUID()))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_AUTHORIZED_OTHER);
    }

    @Test
    void sixthSendWithinOneSecond_isLocked() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        UUID roomId = UUID.fromString(roomUuid);

        for (int i = 0; i < 5; i++) {
            messageService.sendMessage(roomId, buyerId, request("m" + i, List.of()));
        }

        assertThatThrownBy(() -> messageService.sendMessage(roomId, buyerId, request("m5", List.of())))
                .isInstanceOf(BusinessException.class)
                .extracting((ex) -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MESSAGE_SEND_LOCKED);
    }

    private ChatRoom saveRoom(UUID buyerId, UUID sellerId) {
        Instant now = Instant.now();
        ChatRoom room = ChatRoom.builder()
                .roomUuid(UUID.randomUUID().toString())
                .productUuid(UUID.randomUUID().toString())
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
                .updatedAt(now)
                .build();
        return chatRoomRepository.save(room);
    }

    private MessageSendRequest request(String content, List<String> mediaKeys) throws Exception {
        MessageSendRequest request = new MessageSendRequest();
        setField(request, "content", content);
        setField(request, "mediaKeys", mediaKeys);
        return request;
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
