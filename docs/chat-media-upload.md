# 채팅 미디어 업로드 (상품 구조와 통일)

채팅은 **S3 presigned URL을 직접 발급하지 않는다.**  
상품과 같이 Next + 미디어 서비스를 쓴다.

## 흐름

```text
프론트 → Next          : 업로드 URL 요청 (+ 형식 정보)
Next   → 프론트        : 업로드 URL
프론트 → S3            : 파일 PUT
프론트 → 미디어 서비스 : 파일 정보 저장
미디어 → 프론트        : TEMP 저장 + mediaUrl(또는 key)
프론트 → 채팅          : POST /api/v1/chats/{chatRoomId}/messages
                         body.mediaKeys = [미디어 서비스 식별자...]
```

## 역할

| 구성 | 역할 |
| :--- | :--- |
| Next | 업로드 URL 발급 |
| 프론트 | URL 요청, S3 PUT, 미디어 메타 저장 요청, 채팅 메시지 전송 |
| 미디어 서비스 | 파일 정보·TEMP 저장, mediaUrl/key 응답 |
| S3 | 파일 저장소 |
| 채팅 | 방 참여자 검증 후 메시지에 mediaKeys만 저장. S3/URL 발급 없음 |

## 채팅 정책 (메시지 쪽)

- mediaKeys 최대 10
- 확장자: png, jpg, jpeg, mp4, mov
- 메시지 전송 rate limit: 1초 5회 → 10초 잠금
- DB 미디어 메타 보관: 최대 약 3개월(`purge_at`)

## 남은 확정 사항

- 미디어 서비스가 채팅에 넣을 **정확한 식별자 필드**(key vs mediaUrl)
- 채팅용 버킷/프리픽스(상품과 동일 여부)
- Next 업로드 API path·요청 body (상품과 동일 재사용 여부)
