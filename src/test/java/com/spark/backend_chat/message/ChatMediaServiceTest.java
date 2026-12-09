package com.spark.backend_chat.message;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import com.spark.backend_chat.common.media.ChatMediaStorage;
import com.spark.backend_chat.message.dto.request.MediaUploadUrlRequest;
import com.spark.backend_chat.message.dto.response.MediaUploadUrlResponse;
import com.spark.backend_chat.message.service.ChatMediaService;
import com.spark.backend_chat.room.document.ChatParticipant;
import com.spark.backend_chat.room.document.ChatRoom;
import com.spark.backend_chat.room.enums.ChatRoomStatus;
import com.spark.backend_chat.room.enums.ParticipantRole;
import com.spark.backend_chat.room.repository.ChatRoomRepository;
import com.spark.backend_chat.support.MongoTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
class ChatMediaServiceTest extends MongoTestSupport {

    @Autowired
    private ChatMediaService chatMediaService;

    @Autowired
    private ChatRoomRepository chatRoomRepository;

    @MockitoBean
    private ChatMediaStorage chatMediaStorage;

    private String roomUuid;

    @AfterEach
    void cleanUp() {
        if (roomUuid != null) {
            chatRoomRepository.findByRoomUuid(roomUuid).ifPresent(chatRoomRepository::delete);
            roomUuid = null;
        }
    }

    @Test
    void createUploadUrl_returnsPresignedPutContract() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        when(chatMediaStorage.isConfigured()).thenReturn(true);
        when(chatMediaStorage.createUploadUrl(anyString(), eq("image/jpeg"), eq(2048L), any(Duration.class)))
                .thenReturn("https://s3.example/upload");

        MediaUploadUrlResponse response = chatMediaService.createUploadUrl(
                UUID.fromString(roomUuid),
                buyerId,
                uploadRequest("shot.JPG", "image/jpeg", 2048L)
        );

        assertThat(response.getUploadUrl()).isEqualTo("https://s3.example/upload");
        assertThat(response.getContentType()).isEqualTo("image/jpeg");
        assertThat(response.getFileSize()).isEqualTo(2048L);
        assertThat(response.getExpiresInSeconds()).isGreaterThanOrEqualTo(60);
        assertThat(response.getMediaKey()).startsWith("chats/" + roomUuid + "/" + buyerId + "/");
        assertThat(response.getMediaKey()).endsWith(".jpg");
        verify(chatMediaStorage).createUploadUrl(eq(response.getMediaKey()), eq("image/jpeg"), eq(2048L), any(Duration.class));
    }

    @Test
    void createUploadUrl_rejectsOversizedImage() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        when(chatMediaStorage.isConfigured()).thenReturn(true);

        assertThatThrownBy(() -> chatMediaService.createUploadUrl(
                UUID.fromString(roomUuid),
                buyerId,
                uploadRequest("big.png", "image/png", 11L * 1024 * 1024)
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    void createUploadUrl_rejectsNonParticipantAndBadType() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        when(chatMediaStorage.isConfigured()).thenReturn(true);

        assertThatThrownBy(() -> chatMediaService.createUploadUrl(
                UUID.fromString(roomUuid),
                UUID.randomUUID(),
                uploadRequest("a.png", "image/png", 100L)
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.NOT_AUTHORIZED_OTHER);

        assertThatThrownBy(() -> chatMediaService.createUploadUrl(
                UUID.fromString(roomUuid),
                buyerId,
                uploadRequest("a.png", "image/jpeg", 100L)
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    void createUploadUrl_requiresConfiguredStorage() throws Exception {
        UUID buyerId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        roomUuid = saveRoom(buyerId, sellerId).getRoomUuid();
        when(chatMediaStorage.isConfigured()).thenReturn(false);

        assertThatThrownBy(() -> chatMediaService.createUploadUrl(
                UUID.fromString(roomUuid),
                buyerId,
                uploadRequest("a.png", "image/png", 100L)
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MEDIA_STORAGE_NOT_CONFIGURED);
    }

    private ChatRoom saveRoom(UUID buyerId, UUID sellerId) {
        Instant now = Instant.now();
        return chatRoomRepository.save(ChatRoom.builder()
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
                .build());
    }

    private MediaUploadUrlRequest uploadRequest(String fileName, String contentType, long fileSize) throws Exception {
        MediaUploadUrlRequest request = new MediaUploadUrlRequest();
        setField(request, "fileName", fileName);
        setField(request, "contentType", contentType);
        setField(request, "fileSize", fileSize);
        return request;
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
