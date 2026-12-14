# 채팅 미디어 업로드 (frontend-user develop)

채팅 서버는 **S3 presigned URL을 직접 발급하지 않는다.**  
업로드 URL은 Next(`/api/media/upload-url`, `purpose=chat`)가 담당한다.

## 흐름

```text
프론트 → Next          : 업로드 URL 요청 (purpose=chat, 확장자·크기)
Next   → 프론트        : uploadUrl + objectKey
프론트 → S3            : PUT (Content-Length 포함)
프론트 → 채팅          : POST /api/v1/chats/{chatRoomId}/messages
                         body.mediaKeys = [objectKey]
```

채팅 메시지는 **objectKey만 저장**한다. 상품 플로우의 미디어 TEMP 등록은 채팅에서 필수가 아니다.

## objectKey 계약

frontend-user develop 채팅·프로필 업로드와 동일하다.

```text
{prefix}/{memberId}/{uuid}.{ext}
```

| 항목 | 값 |
| :--- | :--- |
| prefix | `CHAT_MEDIA_KEY_PREFIX` / Next `S3_CHAT_UPLOAD_PREFIX` (기본 `chat`) |
| memberId | 업로드·전송하는 회원 UUID (`X-Member-UUID`) |
| uuid | 파일용 UUID |
| ext | `png` / `jpg` / `jpeg` / `mp4` / `mov` |

예: `chat/550e8400-e29b-41d4-a716-446655440000/7c9e6679-7425-40de-944b-e07fc1f90ae7.png`

전송 시 채팅은 위 형식을 검증하고, **키의 memberId가 전송자와 일치**해야 한다. 타인 키·다른 prefix·조각 수·파일명 형식 오류는 `INVALID_REQUEST(400, 4002)`.  
S3 객체 존재 여부는 저장 전에 확인하지 않는다. Next grant도 채팅 API와는 별개다.

## 역할

| 구성 | 역할 |
| :--- | :--- |
| Next | 채팅용 업로드 URL·objectKey 발급 (`chat/{memberId}/{uuid}.ext`) |
| 프론트 | URL 요청, S3 PUT, `mediaKeys`로 메시지 전송, 필요 시 표시용 URL 해석 |
| S3 | 파일 저장소 |
| 채팅 | 참여자·objectKey 형식·전송자 일치 검증 후 메시지에 key 저장. 응답에 `mediaKeys` + (설정 시) `mediaUrls` |

## 열람 URL

DB에는 key만 둔다. 표시용 URL은 둘 중 하나.

1. **채팅 응답 `mediaUrls`**: `CHAT_MEDIA_PUBLIC_BASE_URL`이 있으면 `base + objectKey`를 함께 내려준다 (공개 GET/CDN인 경우).
2. **프론트/Next**: base URL이 비어 있으면 FE가 objectKey로 view URL을 만든다.

## 채팅 정책

- mediaKeys 최대 10
- 확장자: png, jpg, jpeg, mp4, mov
- 메시지 전송 rate limit: 1초 5회 → 10초 잠금
- DB 미디어 메타 보관: 최대 약 3개월(`purge_at`)
