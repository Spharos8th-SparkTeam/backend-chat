# backend-chat API 정의서 (채팅 서비스)

> REST 회원 식별은 Gateway가 검증한 `X-Member-UUID`와 `X-Internal-Token`으로 받는다.
> 실시간 구독은 `STOMP CONNECT`의 `Authorization: Bearer` 액세스 토큰을 채팅 서버가 직접 검증한다.
> 공식 API 시트에는 채팅 구분의 req/res가 아직 없다. 아래 URI는 기능명세서(No.23~25)와 Gateway 경로(`/api/v1/chats/**`, `/ws`)에 맞춘 **잠정 정의**다.
> 채팅방 생성·목록·나가기·읽음, 메시지 조회·전송·시스템 메시지, 방 구독은 연동됨. 번역은 stub이다.

| 요구사항 이름 | HTTP 메소드 | Version | URI | req | res | 비고 |
|---|---|---|---|---|---|---|
| 채팅방 목록 조회 | GET | /api/v1 | /chats | Header: X-Member-UUID | ChatRoomSummaryResponse[] | 메시지 없는 방은 미노출 |
| 채팅방 생성 | POST | /api/v1 | /chats | Header: X-Member-UUID<br>body: productId, sellerId | ChatRoomCreateResponse | 상품글 채팅하기, 1:1 |
| 채팅방 나가기 | POST | /api/v1 | /chats/{chatRoomId}/leave | Header: X-Member-UUID | ChatRoomLeaveResponse | soft delete |
| 채팅방 읽음 처리 | POST | /api/v1 | /chats/{chatRoomId}/read | Header: X-Member-UUID | ChatRoomReadResponse | 요청자 unread_count를 0으로 |
| 메시지 목록 조회 | GET | /api/v1 | /chats/{chatRoomId}/messages | Header: X-Member-UUID | MessageResponse[] | systemCode, warningCode, purchaseId 포함 |
| 메시지 전송 | POST | /api/v1 | /chats/{chatRoomId}/messages | Header: X-Member-UUID<br>body: content, mediaKeys | MessageResponse | media 최대 10. 외부결제·개인정보 문구면 경고 메시지 추가 |
| 시스템 메시지 생성 | POST | /api/v1 | /chats/{chatRoomId}/system-messages | Header: X-Member-UUID<br>body: systemCode, purchaseId, content | MessageResponse | PURCHASE_REQUEST / PAYMENT_REQUEST / PURCHASE_REJECTED |
| 메시지 번역 | POST | /api/v1 | /chats/messages/{messageId}/translate | Header: X-Member-UUID<br>body: targetLanguage | MessageTranslateResponse | 번역 제공자 미확정 |

## 프론트 연동 가능 API (현재)

공통 헤더: `X-Member-UUID` (Gateway 전 회원 식별)

| 연동 | Method | Path | 비고 |
|---|---|---|---|
| ✅ 가능 | POST | `/api/v1/chats` | 상품 상세의 판매자 UUID가 sellerId와 같을 때만 생성. 같은 상품·구매자는 기존 방 반환 |
| ✅ 가능 | GET | `/api/v1/chats` | 목록. 메시지 있는 방만. `unreadCount` 포함 |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/leave` | soft leave (`left_at`) |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/read` | 내 unread를 0으로 |
| ✅ 가능 | GET | `/api/v1/chats/{chatRoomId}/messages` | 참여자만. 채팅 Mongo `messages` |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/messages` | 본문 또는 mediaKeys. 1초 5회째 전송 후 10초 제한. 경고 문구면 시스템 경고 추가 |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/system-messages` | 구매 카드. body: `systemCode`, `purchaseId`, `content` |
| ❌ 아직 | POST | `/api/v1/chats/messages/{messageId}/translate` | stub: `FEATURE_NOT_READY(501, 5100)` |
| ✅ 가능 | STOMP | `/ws` | 구독 `/topic/rooms/{chatRoomId}`. 메시지 쓰기는 REST |

## stub / 구현 동작

- 채팅방 목록: 참여 중(`left_at` null)이고 `last_message_at` 있는 방만 반환. `unreadCount`는 요청자 기준
- 채팅방 생성: `GET /api/v1/products/{productUuid}`의 판매자 UUID가 `sellerId`와 같고, 요청자가 그 판매자가 아닐 때만 생성. 같은 상품·구매자 방은 재사용. 판매자 불일치는 `INVALID_REQUEST(400, 4002)`. 상품 조회 실패는 `PRODUCT_LOOKUP_FAILED(502, 5020)`. 나간 구매자의 재생성은 `CHAT_ROOM_ALREADY_LEFT(409, 4090)`
- 채팅방 나가기: `participants.$.left_at` 원자 갱신 (동시 퇴장 시 상대 `left_at` 보존)
- 채팅방 읽음: 요청자 `unread_count`만 0
- 메시지 목록: 나가지 않은 참여자만 `messages`를 시간순으로 반환
- 메시지 전송: `messages` 저장 후 `last_message_at`·미리보기·상대 `unread_count` 갱신. 최근 1초에 5건이면 `MESSAGE_SEND_LOCKED(429, 9000)`. 외부결제·개인정보 문구면 경고 시스템 메시지를 이어서 저장
- 시스템 메시지: 참여자가 `systemCode` + `purchaseId`로 구매 카드 저장. 상대 unread 증가
- 메시지 번역: `FEATURE_NOT_READY(501, 5100)`
- 실시간: `ws://게이트웨이/ws`로 STOMP 연결. Gateway develop의 `backend-chat-websocket` 라우트가 `/ws`,`/ws/**`(Upgrade: websocket)를 `lb:ws://backend-chat`으로 넘긴다. `CONNECT` 헤더 `Authorization: Bearer {accessToken}`. 구독은 참여 중인 방의 `/topic/rooms/{chatRoomId}`만. 방 나가기 후 늦게 등록된 구독은 구독 완료 시점에 다시 참여자를 확인해 회수한다. 같은 세션 publish 순서는 `setPreservePublishOrder(true)`로 유지한다. `SEND`는 거절하고 메시지 저장은 `POST /messages`가 담당한다. 저장에 성공한 사용자 메시지, 경고 메시지, 새 시스템 메시지를 같은 경로로 푸시한다. 본문은 `MessageResponse`와 같다.

## 진행 상태

| 단계 | 상태 |
|---|---|
| 환경 설정 | 완료 |
| 기능·API 문서 반영 | 완료 |
| API 골격 / stub | 번역 stub |
| MongoDB Document | 완료 |
| 채팅방 목록·나가기 | 완료 |
| 채팅방 생성 | 완료 (상품 판매자 UUID 일치 확인) |
| 메시지 조회·전송 | 완료 |
| 읽음·안 읽은 수 | 완료 |
| 시스템 메시지·전송 경고 | 완료 |
| 메시지 번역 | 번역 제공자 확정 후 |
| 실시간(WebSocket) | 완료 (방 구독, 저장 후 푸시) |
| 메시지 번역·미디어 | 이후 단계 |
