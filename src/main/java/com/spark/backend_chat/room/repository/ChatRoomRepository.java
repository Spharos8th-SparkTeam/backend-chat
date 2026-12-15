package com.spark.backend_chat.room.repository;

import com.spark.backend_chat.room.document.ChatRoom;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface ChatRoomRepository extends MongoRepository<ChatRoom, String> {

    Optional<ChatRoom> findByRoomUuid(String roomUuid);

    Optional<ChatRoom> findFirstByProductUuidAndBuyerUuidAndBuyerLeftAtIsNullOrderByCreatedAtDesc(
            String productUuid,
            String buyerUuid
    );

    List<ChatRoom> findByProductUuidAndBuyerUuid(String productUuid, String buyerUuid);

    // 목록: 메시지가 한 건 이상 있는 방만 (last_message_at not null)
    List<ChatRoom> findByParticipantsMemberUuidAndLastMessageAtNotNullOrderByLastMessageAtDesc(
            String memberUuid
    );
}
