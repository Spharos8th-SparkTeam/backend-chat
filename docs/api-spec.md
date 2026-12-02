# backend-chat API 정의서 (채팅 서비스)

> 회원 식별은 Gateway 연동 전 `X-Member-UUID` 헤더로 받는다.
> JWT 검증은 Gateway 책임이며 본 서비스에 Security/JWT를 두지 않는다.
> 공식 API 시트에는 채팅 구분의 req/res가 아직 없다. 아래 URI는 기능명세서(No.23~25)와 Gateway 경로(`/api/v1/chats/**`)에 맞춘 **잠정 정의**다.
> 채팅방 목록·나가기·읽음, 메시지 조회·전송·시스템 메시지는 연동됨. 생성은 상품 판매자 검증 전 stub. 번역은 stub이다.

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
| ❌ 개발중 | POST | `/api/v1/chats` | stub: `FEATURE_NOT_READY(501, 5100)` — 상품 실판매자 검증 연동 후 오픈 |
| ✅ 가능 | GET | `/api/v1/chats` | 목록. 메시지 있는 방만. `unreadCount` 포함 |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/leave` | soft leave (`left_at`) |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/read` | 내 unread를 0으로 |
| ✅ 가능 | GET | `/api/v1/chats/{chatRoomId}/messages` | 참여자만. 채팅 Mongo `messages` |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/messages` | 본문 또는 mediaKeys. 1초 5회째 전송 후 10초 제한. 경고 문구면 시스템 경고 추가 |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/system-messages` | 구매 카드. body: `systemCode`, `purchaseId`, `content` |
| ❌ 아직 | POST | `/api/v1/chats/messages/{messageId}/translate` | stub: `FEATURE_NOT_READY(501, 5100)` |

## stub / 구현 동작

- 채팅방 목록: 참여 중(`left_at` null)이고 `last_message_at` 있는 방만 반환. `unreadCount`는 요청자 기준
- 채팅방 생성: `FEATURE_NOT_READY(501, 5100)` (상품 서비스 실판매자 검증 연동 전 비공개)
  - 내부 생성/재사용 로직(퇴장·seller 불일치 거절 등)은 유지. 연동 후 공개 예정
- 채팅방 나가기: `participants.$.left_at` 원자 갱신 (동시 퇴장 시 상대 `left_at` 보존)
- 채팅방 읽음: 요청자 `unread_count`만 0
- 메시지 목록: 나가지 않은 참여자만 `messages`를 시간순으로 반환
- 메시지 전송: `messages` 저장 후 `last_message_at`·미리보기·상대 `unread_count` 갱신. 최근 1초에 5건이면 `MESSAGE_SEND_LOCKED(429, 9000)`. 외부결제·개인정보 문구면 경고 시스템 메시지를 이어서 저장
- 시스템 메시지: 참여자가 `systemCode` + `purchaseId`로 구매 카드 저장. 상대 unread 증가
- 메시지 번역: `FEATURE_NOT_READY(501, 5100)`

## 진행 상태

| 단계 | 상태 |
|---|---|
| 환경 설정 | 완료 |
| 기능·API 문서 반영 | 완료 |
| API 골격 / stub | 생성·번역 stub |
| MongoDB Document | 완료 |
| 채팅방 목록·나가기 | 완료 |
| 채팅방 생성 | 개발중 (상품 판매자 검증 연동 후) |
| 메시지 조회·전송 | 완료 |
| 읽음·안 읽은 수 | 완료 |
| 시스템 메시지·전송 경고 | 완료 |
| 메시지 번역 | 번역 제공자 확정 후 |
| 실시간(WebSocket)·번역·미디어 | 이후 단계 |
