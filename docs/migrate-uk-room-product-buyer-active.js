// Dev/Prod 기존 DB: 전체 unique → 활성 방만 partial unique
//
// 배포 순서 (필수):
//   1) 이 스크립트로 새 인덱스 생성·확인 후 옛 인덱스 제거
//   2) 그다음 chat-service 새 버전 배포 (#51 leave 후 재생성)
//
// 전환 중 unique 유지: create("uk_room_product_buyer_active") → 확인 → drop("uk_room_product_buyer")
// 인덱스 이름은 반드시 문자열.
//
// 실행 예 (Dev Docker mongo):
//   docker exec -i mongo mongosh < docs/migrate-uk-room-product-buyer-active.js

const chatDb = db.getSiblingDB("respark_chat");

print("=== before ===");
printjson(chatDb.chat_room.getIndexes());

chatDb.chat_room.createIndex(
  { product_uuid: 1, buyer_uuid: 1 },
  {
    unique: true,
    name: "uk_room_product_buyer_active",
    partialFilterExpression: { buyer_left_at: null },
  },
);

const names = chatDb.chat_room.getIndexes().map((idx) => idx.name);
if (names.indexOf("uk_room_product_buyer_active") < 0) {
  throw new Error('missing index: "uk_room_product_buyer_active"');
}
print('verified index: "uk_room_product_buyer_active"');

try {
  chatDb.chat_room.dropIndex("uk_room_product_buyer");
  print('dropped index: "uk_room_product_buyer"');
} catch (e) {
  print('dropIndex("uk_room_product_buyer"): ' + e);
}

print("=== after ===");
printjson(chatDb.chat_room.getIndexes());
print("done: partial unique active; legacy full unique removed if present");
