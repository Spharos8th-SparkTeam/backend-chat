# backend-chat API 정의서 (채팅 서비스)

> REST 회원 식별은 Gateway가 검증한 `X-Member-UUID`와 `X-Internal-Token`으로 받는다.
> 실시간 구독은 `STOMP CONNECT`의 `Authorization: Bearer` 액세스 토큰을 채팅 서버가 직접 검증한다.
> 공식 API 시트에는 채팅 구분의 req/res가 아직 없다. 아래 URI는 기능명세서(No.23~25)와 Gateway 경로(`/api/v1/chats/**`, `/ws`)에 맞춘 **잠정 정의**다.
> 채팅방 생성·목록·나가기·읽음, 메시지 조회·전송·시스템 메시지·번역, 방 구독은 연동됨.

| 요구사항 이름 | HTTP 메소드 | Version | URI | req | res | 비고 |
|---|---|---|---|---|---|---|
| 채팅방 목록 조회 | GET | /api/v1 | /chats | Header: X-Member-UUID | ChatRoomSummaryResponse[] | 메시지 없는 방은 미노출 |
| 채팅방 생성 | POST | /api/v1 | /chats | Header: X-Member-UUID<br>body: productId, sellerId | ChatRoomCreateResponse | 상품글 채팅하기, 1:1 |
| 채팅방 나가기 | POST | /api/v1 | /chats/{chatRoomId}/leave | Header: X-Member-UUID | ChatRoomLeaveResponse | soft delete |
| 채팅방 읽음 처리 | POST | /api/v1 | /chats/{chatRoomId}/read | Header: X-Member-UUID | ChatRoomReadResponse | 요청자 unread_count를 0으로 |
| 메시지 목록 조회 | GET | /api/v1 | /chats/{chatRoomId}/messages | Header: X-Member-UUID | MessageResponse[] | systemCode, warningCode, purchaseId 포함 |
| 메시지 전송 | POST | /api/v1 | /chats/{chatRoomId}/messages | Header: X-Member-UUID<br>body: content, mediaKeys | MessageResponse | media 최대 10. mediaKey는 `chats/{roomId}/{memberId}/...` 만 허용 |
| 미디어 업로드 URL | POST | /api/v1 | /chats/{chatRoomId}/media/upload-url | Header: X-Member-UUID<br>body: fileName, contentType, fileSize | MediaUploadUrlResponse | S3 presigned PUT(Content-Length=fileSize). 사진≤10MB·영상≤100MB. png/jpg/jpeg/mp4/mov, 메시지당 mediaKeys≤10 |
| 시스템 메시지 생성 | POST | /api/v1 | /chats/{chatRoomId}/system-messages | Header: X-Member-UUID<br>body: systemCode, purchaseId, content | MessageResponse | PURCHASE_REQUEST / PAYMENT_REQUEST / PURCHASE_REJECTED |
| 메시지 번역 | POST | /api/v1 | /chats/messages/{messageId}/translate | Header: X-Member-UUID<br>body: targetLanguage | MessageTranslateResponse | Google Cloud Translation API (Basic v2) |

## 프론트 연동 가능 API (현재)

공통 헤더: `X-Member-UUID` (Gateway 전 회원 식별)

| 연동 | Method | Path | 비고 |
|---|---|---|---|
| ✅ 가능 | POST | `/api/v1/chats` | 상품 상세의 판매자 UUID가 sellerId와 같을 때만 생성. 같은 상품·구매자는 기존 방 반환 |
| ✅ 가능 | GET | `/api/v1/chats` | 목록. 메시지 있는 방만. `unreadCount` 포함 |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/leave` | soft leave (`left_at`) |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/read` | 내 unread를 0으로 |
| ✅ 가능 | GET | `/api/v1/chats/{chatRoomId}/messages` | 참여자만. 채팅 Mongo `messages` |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/messages` | 본문 또는 mediaKeys. mediaKey는 본인 upload-url 발급분(`chats/{roomId}/{memberId}/...`). 1초 5회째 전송 후 10초 제한 |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/media/upload-url` | body: `fileName`, `contentType`, `fileSize`. 응답: `uploadUrl`, `mediaKey`, `contentType`, `fileSize`, `expiresInSeconds`. PUT 시 Content-Type·Content-Length 일치 |
| ✅ 가능 | POST | `/api/v1/chats/{chatRoomId}/system-messages` | 구매 카드. body: `systemCode`, `purchaseId`, `content` |
| ✅ 가능 | POST | `/api/v1/chats/messages/{messageId}/translate` | Google Translation. body: `targetLanguage`(예: `en`, `ko`, `ceb`). 같은 언어는 캐시. 캐시 miss는 회원당 1초 5회 후 10초 제한. Google 키는 `x-goog-api-key` 헤더 |
| ✅ 가능 | STOMP | `/ws` | 구독 `/user/queue/rooms/{chatRoomId}`. 메시지 쓰기는 REST. 서버는 활성 참여자에게만 푸시 |

## stub / 구현 동작

- 채팅방 목록: 참여 중(`left_at` null)이고 `last_message_at` 있는 방만 반환. `unreadCount`는 요청자 기준
- 채팅방 생성: `GET /api/v1/products/{productUuid}`의 판매자 UUID가 `sellerId`와 같고, 요청자가 그 판매자가 아닐 때만 생성. 같은 상품·구매자 방은 재사용. 판매자 불일치는 `INVALID_REQUEST(400, 4002)`. 상품 조회 실패는 `PRODUCT_LOOKUP_FAILED(502, 5020)`. 나간 구매자의 재생성은 `CHAT_ROOM_ALREADY_LEFT(409, 4090)`
- 채팅방 나가기: `participants.$.left_at` 원자 갱신 (동시 퇴장 시 상대 `left_at` 보존)
- 채팅방 읽음: 요청자 `unread_count`만 0
- 메시지 목록: 나가지 않은 참여자만 `messages`를 시간순으로 반환
- 메시지 전송: `messages` 저장 후 `last_message_at`·미리보기·상대 `unread_count` 갱신. 최근 1초에 5건이면 `MESSAGE_SEND_LOCKED(429, 9000)`. 외부결제·개인정보 문구면 경고 시스템 메시지를 이어서 저장. `mediaKeys`는 `chats/{chatRoomId}/{memberId}/` 접두사만 허용
- 미디어 업로드 URL: 활성 참여자만. `CHAT_S3_BUCKET` 없으면 `MEDIA_STORAGE_NOT_CONFIGURED(503, 5030)`. S3 Presigner 실패는 `MEDIA_UPLOAD_FAILED(502, 5022)`. 사진 png/jpg/jpeg(기본 10MB), 동영상 mp4/mov(기본 100MB). 메시지당 mediaKeys 최대 10. DB 미디어 메타는 90일(`purge_at`). 프론트 흐름: upload-url(`fileSize` 포함) → `uploadUrl`에 PUT(Content-Type·Content-Length 일치) → 발급 `mediaKey`(`chats/{room}/{member}/{uuid}.{ext}`)로 메시지 전송
- 메시지 mediaKeys: 발급 형식만 허용. 다른 방/회원·중첩 경로·임의 파일명은 `INVALID_REQUEST(400, 4002)`
- 시스템 메시지: 참여자가 `systemCode` + `purchaseId`로 구매 카드 저장. 상대 unread 증가
- 메시지 번역: 참여자만 가능. 본문 없는(미디어만) 메시지는 `INVALID_REQUEST(400, 4002)`. 같은 `targetLanguage`는 `translations` 캐시를 반환. 캐시 miss 시 Google Cloud Translation Basic(v2)를 `x-goog-api-key` 헤더로 호출하고 `provider=google`로 저장. 같은 메시지·언어의 동시 요청은 in-flight 결과를 공유한다. 회원당 최근 1초 Google 호출 시도 5회면 `TRANSLATION_LOCKED(429, 9001)`로 10초 제한. API 키 누락·외부 실패는 `TRANSLATION_FAILED(502, 5021)`. 언어 코드는 `en`, `ceb`처럼 2~3글자(+옵션 지역) 허용
- 실시간: `ws://게이트웨이/ws`로 STOMP 연결. Gateway develop의 `backend-chat-websocket` 라우트가 `/ws`,`/ws/**`(Upgrade: websocket)를 `lb:ws://backend-chat`으로 넘긴다. `CONNECT` 헤더 `Authorization: Bearer {accessToken}`. 구독은 참여 중인 방의 `/user/queue/rooms/{chatRoomId}`만. 서버는 방 topic 브로드캐스트 대신, 저장 시점의 활성 참여자(`left_at` null)에게만 `convertAndSendToUser`로 푸시한다. 따라서 퇴장 후에는 구독이 남아 있어도 새 메시지를 받지 않는다. 같은 세션 publish 순서는 `setPreservePublishOrder(true)`로 유지한다. `SEND`는 거절하고 메시지 저장은 `POST /messages`가 담당한다. 본문은 `MessageResponse`와 같다.

## 진행 상태

| 단계 | 상태 |
|---|---|
| 환경 설정 | 완료 |
| 기능·API 문서 반영 | 완료 |
| API 골격 / stub | 완료 |
| MongoDB Document | 완료 |
| 채팅방 목록·나가기 | 완료 |
| 채팅방 생성 | 완료 (상품 판매자 UUID 일치 확인) |
| 메시지 조회·전송 | 완료 |
| 읽음·안 읽은 수 | 완료 |
| 시스템 메시지·전송 경고 | 완료 |
| 메시지 번역 | 완료 (Google Cloud Translation) |
| 실시간(WebSocket) | 완료 (방 구독, 저장 후 푸시) |
| 미디어 업로드 URL | 완료 (S3 presigned PUT). 조회용 download URL은 이후 |
| 미디어 | 업로드 발급 완료. 열람 URL·용량 제한은 이후 |
