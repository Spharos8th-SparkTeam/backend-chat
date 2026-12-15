// Dev/Prod 기존 DB: 전체 unique → 활성 방만 partial unique
//
// 배포 순서 (필수):
//   1) 이 스크립트로 새 인덱스 생성·확인 후 옛 인덱스 제거 (실패 시 여기서 중단)
//   2) 그다음 chat-service 새 버전 배포 (#51 leave 후 재생성)
//
// 전환 중 unique 유지: create("uk_room_product_buyer_active") → 확인 → drop("uk_room_product_buyer")
// 인덱스 이름은 반드시 문자열.
// drop 은 IndexNotFound(이미 없음)만 무시. 권한 오류 등은 throw 하여 전환 실패로 둔다.
//
// 실행 예 (Dev Docker mongo):
//   docker exec -i mongo mongosh < docs/migrate-uk-room-product-buyer-active.js

const chatDb = db.getSiblingDB("respark_chat");

function indexNames() {
  return chatDb.chat_room.getIndexes().map((idx) => idx.name);
}

function isIndexNotFound(error) {
  if (error == null) {
    return false;
  }
  if (error.code === 27 || error.codeName === "IndexNotFound") {
    return true;
  }
  const message = String(error.message || error);
  return message.indexOf("index not found") >= 0 || message.indexOf("IndexNotFound") >= 0;
}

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

if (indexNames().indexOf("uk_room_product_buyer_active") < 0) {
  throw new Error('missing index after create: "uk_room_product_buyer_active"');
}
print('verified index: "uk_room_product_buyer_active"');

try {
  chatDb.chat_room.dropIndex("uk_room_product_buyer");
  print('dropped index: "uk_room_product_buyer"');
} catch (e) {
  if (!isIndexNotFound(e)) {
    throw e;
  }
  print('dropIndex("uk_room_product_buyer"): already absent (IndexNotFound)');
}

const afterNames = indexNames();
print("=== after ===");
printjson(chatDb.chat_room.getIndexes());

if (afterNames.indexOf("uk_room_product_buyer_active") < 0) {
  throw new Error('migration failed: missing "uk_room_product_buyer_active"');
}
if (afterNames.indexOf("uk_room_product_buyer") >= 0) {
  throw new Error(
    'migration failed: legacy "uk_room_product_buyer" still present — do not deploy chat-service'
  );
}

print("done: partial unique active; legacy full unique removed");
