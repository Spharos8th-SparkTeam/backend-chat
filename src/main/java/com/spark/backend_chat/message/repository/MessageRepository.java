package com.spark.backend_chat.message.repository;

import com.spark.backend_chat.message.document.ChatMessage;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MessageRepository extends MongoRepository<ChatMessage, String> {

    Optional<ChatMessage> findByMessageUuid(String messageUuid);

    List<ChatMessage> findByRoomUuidOrderByCreatedAtAsc(String roomUuid);

    List<ChatMessage> findByPurchaseUuid(String purchaseUuid);

    long countByRoomUuidAndSenderUuidAndCreatedAtGreaterThanEqual(
            String roomUuid,
            String senderUuid,
            Instant createdAt
    );

    void deleteByRoomUuid(String roomUuid);
}
