# backend-chat API 정의서 (채팅 서비스)

> 회원 식별은 Gateway 연동 전 `X-Member-UUID` 헤더로 받는다.
> JWT 검증은 Gateway 책임이며 본 서비스에 Security/JWT를 두지 않는다.
> 공식 API 시트에는 채팅 구분의 req/res가 아직 없다. 아래 URI는 기능명세서(No.23~25)와 Gateway 경로(`/api/v1/chats/**`)에 맞춘 **잠정 정의**다.
> 채팅방 API(목록/생성/나가기)는 Mongo Document·Repository 연동 완료. 메시지 API는 아직 stub이다.

| 요구사항 이름 | HTTP 메소드 | Version | URI | req | res | 비고 |
|---|---|---|---|---|---|---|
| 채팅방 목록 조회 | GET | /api/v1 | /chats | Header: X-Member-UUID | ChatRoomSummaryResponse[] | 메시지 없는 방은 미노출 |
| 채팅방 생성 | POST | /api/v1 | /chats | Header: X-Member-UUID<br>body: productId, sellerId | ChatRoomCreateResponse | 상품글 채팅하기, 1:1 |
| 채팅방 나가기 | POST | /api/v1 | /chats/{chatRoomId}/leave | Header: X-Member-UUID | ChatRoomLeaveResponse | soft delete |
| 메시지 목록 조회 | GET | /api/v1 | /chats/{chatRoomId}/messages | Header: X-Member-UUID | MessageResponse[] | |
| 메시지 전송 | POST | /api/v1 | /chats/{chatRoomId}/messages | Header: X-Member-UUID<br>body: content, mediaKeys | MessageResponse | media 최대 10 |
| 메시지 번역 | POST | /api/v1 | /chats/messages/{messageId}/translate | Header: X-Member-UUID<br>body: targetLanguage | MessageTranslateResponse | 번역 제공자 미확정 |

## 프론트 연동 가능 API (현재)

공통 헤더: `X-Member-UUID` (Gateway 전 회원 식별)

| 연동 | Method | Path | 비고 |
|---|---|---|---|
| ✅ 가능 | POST | `/api/v1/chats` | 방 생성. body: `productId`, `sellerId`. 같은 product+buyer면 기존 방 반환 |
| ✅ 가능 | GET | `/api/v1/chats` | 목록. 메시지 있는 방만. 응답은 UUID·미리보기만 (닉네임/상품정보는 타 서비스) |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/leave` | soft leave (`left_at`) |
| ❌ 아직 | GET | `/api/v1/chats/{chatRoomId}/messages` | stub: 빈 배열 |
| ❌ 아직 | POST | `/api/v1/chats/{chatRoomId}/messages` | stub: `FEATURE_NOT_READY(501, 5100)` |
| ❌ 아직 | POST | `/api/v1/chats/messages/{messageId}/translate` | stub: `FEATURE_NOT_READY(501, 5100)` |

## stub / 구현 동작

- 채팅방 목록: 참여 중(`left_at` null)이고 `last_message_at` 있는 방만 반환
- 채팅방 생성: `productId + buyer(X-Member-UUID)` 기준 기존 방 재사용, 없으면 생성
  - 구매자가 영구 퇴장한 기존 방이면 `CHAT_ROOM_ALREADY_LEFT(409, 4090)`
  - 기존 방 재사용 시 요청 `sellerId`가 저장된 판매자와 다르면 `INVALID_REQUEST(400, 4002)`
  - 상품 실제 판매자 검증(신규 생성)은 상품 서비스 연동 후 반영 예정 (보류)
- 채팅방 나가기: `participants.$.left_at` 원자 갱신 (동시 퇴장 시 상대 `left_at` 보존)
- 메시지 목록: 빈 배열
- 메시지 전송 / 번역: `FEATURE_NOT_READY(501, 5100)`

## 진행 상태

| 단계 | 상태 |
|---|---|
| 환경 설정 | 완료 |
| 기능·API 문서 반영 | 완료 |
| API 골격 / stub | 메시지 API stub 유지 |
| MongoDB Document | 완료 |
| 채팅방 CRUD | 완료 |
| 메시지 CRUD | 다음 단계 |
| 실시간(WebSocket)·번역·미디어 | 이후 단계 |
