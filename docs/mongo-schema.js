// respark chat — MongoDB schema (draft)
// MySQL ERD의 chat_room + chat_participant 를 chat_room 문서로 합치고,
// 메시지 본문은 messages 컬렉션에 둔다.
//
// 사용:
//   mongosh < docs/mongo-schema.js
//   또는 mongosh 에서 load("docs/mongo-schema.js")

const chatDb = db.getSiblingDB("respark_chat");

// -----------------------------------------------------
// chat_room
// - 상품당 구매자-판매자 1:1 (활성 방만: buyer_left_at null)
// - last_message_at 이 null 이면 목록 미노출 (첫 메시지 전)
// - 나가기는 participants[].left_at (영구 soft leave). 구매자면 buyer_left_at 도 설정
// - 같은 발신자의 최근 1초 전송이 5건이 되는 순간 send_locked_until 로 10초간 후속 전송을 막는다
// - recent_send_at 추가와 잠금은 방 문서 한 번 갱신으로 원자 처리한다. 1초가 지나도 잠금 시각까지 막는다
// -----------------------------------------------------
chatDb.createCollection("chat_room", {
  validator: {
    $jsonSchema: {
      bsonType: "object",
      required: [
        "room_uuid",
        "product_uuid",
        "buyer_uuid",
        "seller_uuid",
        "status",
        "participants",
        "created_at",
        "updated_at",
      ],
      properties: {
        room_uuid: {
          bsonType: "string",
          minLength: 36,
          maxLength: 36,
          description: "채팅방 UUID (외부 API 식별자)",
        },
        product_uuid: {
          bsonType: "string",
          minLength: 36,
          maxLength: 36,
        },
        buyer_uuid: {
          bsonType: "string",
          minLength: 36,
          maxLength: 36,
        },
        seller_uuid: {
          bsonType: "string",
          minLength: 36,
          maxLength: 36,
        },
        status: {
          enum: ["OPEN", "CLOSED"],
        },
        last_message_at: {
          bsonType: ["date", "null"],
          description: "null 이면 목록에서 제외",
        },
        last_message_preview: {
          bsonType: ["string", "null"],
        },
        participants: {
          bsonType: "array",
          minItems: 2,
          maxItems: 2,
          items: {
            bsonType: "object",
            required: ["member_uuid", "role", "unread_count"],
            properties: {
              member_uuid: {
                bsonType: "string",
                minLength: 36,
                maxLength: 36,
              },
              role: {
                enum: ["BUYER", "SELLER"],
              },
              left_at: {
                bsonType: ["date", "null"],
              },
              unread_count: {
                bsonType: "int",
                minimum: 0,
              },
              send_locked_until: {
                bsonType: ["date", "null"],
                description: "레이트리밋 해제 시각. 1초가 지나도 이 시각 전에는 전송 불가",
              },
              recent_send_at: {
                bsonType: "array",
                items: { bsonType: "date" },
                description: "발신자의 최근 전송 시각. 슬라이딩 1초 5회 판정",
              },
            },
          },
        },
        created_at: { bsonType: "date" },
        updated_at: { bsonType: "date" },
      },
    },
  },
  validationAction: "error",
  validationLevel: "strict",
});

chatDb.chat_room.createIndex({ room_uuid: 1 }, { unique: true, name: "uk_room_uuid" });
// 활성 방(구매자 미퇴장)만 product+buyer unique. 나간 방 문서가 남아도 새 방 insert 가능.
//
// 기존 DB 전환 (인덱스 이름 반드시 문자열):
//   1) 아래 partial unique 를 먼저 createIndex
//   2) getIndexes() 로 "uk_room_product_buyer_active" 확인
//   3) dropIndex("uk_room_product_buyer")
//      - IndexNotFound(이미 없음)만 무시, 권한 오류 등은 실패로 중단
//   4) getIndexes() 로 active 존재 + legacy 없음을 검증. 실패 시 배포 금지
//   → 전환 중에도 동시 생성 unique 가 한순간도 비지 않는다.
//   5) 검증 통과 후 chat-service(#51) 배포
//   상세: docs/migrate-uk-room-product-buyer-active.js
chatDb.chat_room.createIndex(
  { product_uuid: 1, buyer_uuid: 1 },
  {
    unique: true,
    name: "uk_room_product_buyer_active",
    partialFilterExpression: { buyer_left_at: null },
  },
);
chatDb.chat_room.createIndex(
  { "participants.member_uuid": 1, last_message_at: -1 },
  { name: "ix_participant_member_last_message" },
);
chatDb.chat_room.createIndex(
  { seller_uuid: 1, last_message_at: -1 },
  { name: "ix_room_seller_last_message" },
);
chatDb.chat_room.createIndex(
  { buyer_uuid: 1, last_message_at: -1 },
  { name: "ix_room_buyer_last_message" },
);

// -----------------------------------------------------
// messages
// - 본문·미디어·시스템 메시지·번역 캐시
// - media.purge_at: 첨부 최대 3개월 보관 정책용
// - purchase_uuid: 구매 신청 카드와 구매 서비스 거래 식별 연결
// -----------------------------------------------------
chatDb.createCollection("messages", {
  validator: {
    $jsonSchema: {
      bsonType: "object",
      required: [
        "message_uuid",
        "room_uuid",
        "sender_role",
        "message_type",
        "created_at",
      ],
      properties: {
        message_uuid: {
          bsonType: "string",
          minLength: 36,
          maxLength: 36,
        },
        room_uuid: {
          bsonType: "string",
          minLength: 36,
          maxLength: 36,
        },
        sender_uuid: {
          bsonType: ["string", "null"],
          description: "SYSTEM 메시지는 null 가능",
        },
        sender_role: {
          enum: ["BUYER", "SELLER", "SYSTEM"],
        },
        message_type: {
          enum: ["TEXT", "IMAGE", "VIDEO", "SYSTEM"],
        },
        system_code: {
          bsonType: ["string", "null"],
          // PURCHASE_REQUEST: 구매 신청 (판매자 수락/거절 UI)
          // PAYMENT_REQUEST: 판매 승인 후 구매자 결제 안내
          // PURCHASE_REJECTED: 판매자 거절 안내
          enum: [
            "PURCHASE_REQUEST",
            "PAYMENT_REQUEST",
            "PURCHASE_REJECTED",
            "EXTERNAL_PAYMENT_WARNING",
            "PERSONAL_INFO_WARNING",
            null,
          ],
        },
        purchase_uuid: {
          bsonType: ["string", "null"],
          minLength: 36,
          maxLength: 36,
          description: "구매 서비스 거래 UUID. PURCHASE_* / PAYMENT_REQUEST 카드 식별용",
        },
        body: {
          bsonType: ["string", "null"],
        },
        media: {
          bsonType: "array",
          maxItems: 10,
          items: {
            bsonType: "object",
            required: ["object_key", "file_type", "file_ext", "sort_order"],
            properties: {
              object_key: { bsonType: "string" },
              file_type: { enum: ["IMAGE", "VIDEO"] },
              file_ext: { enum: ["png", "jpg", "jpeg", "mp4", "mov"] },
              file_size: {
                bsonType: ["long", "null"],
                minimum: 1,
                description: "바이트 수. null 또는 생략은 업로드 연동 전 미확인. 1은 실제 1바이트",
              },
              // 이미 있는 messages 컬렉션은 이 파일을 다시 실행해도 validator가 바뀌지 않는다.
              // 배포 시 collMod로 validator를 갱신해야 file_size: null 첨부가 통과한다.
              sort_order: { bsonType: "int", minimum: 0, maximum: 9 },
              purge_at: { bsonType: ["date", "null"] },
            },
          },
        },
        warning_code: {
          bsonType: ["string", "null"],
          enum: ["EXTERNAL_PAYMENT", "PERSONAL_INFO", null],
        },
        translations: {
          bsonType: "array",
          items: {
            bsonType: "object",
            required: ["language", "text", "provider", "translated_at"],
            properties: {
              language: { bsonType: "string" },
              text: { bsonType: "string" },
              provider: { bsonType: "string" },
              translated_at: { bsonType: "date" },
            },
          },
        },
        created_at: { bsonType: "date" },
      },
    },
  },
  validationAction: "error",
  validationLevel: "strict",
});

chatDb.messages.createIndex({ message_uuid: 1 }, { unique: true, name: "uk_message_uuid" });
chatDb.messages.createIndex({ room_uuid: 1, created_at: 1 }, { name: "ix_room_time" });
chatDb.messages.createIndex({ "media.purge_at": 1 }, { name: "ix_media_purge" });
chatDb.messages.createIndex({ purchase_uuid: 1 }, { name: "ix_purchase_uuid", sparse: true });

print("respark_chat schema applied: chat_room, messages");
