package com.spark.backend_chat.common.error;

import lombok.Getter;

@Getter
public enum ErrorCode {

    MISSING_PATH_VARIABLE(400, 4000, "필수 경로 변수가 누락되었습니다"),
    MISSING_MEMBER_UUID(400, 4001, "회원 식별자가 누락되었습니다"),
    INVALID_REQUEST(400, 4002, "잘못된 요청입니다"),
    NOT_AUTHORIZED_OTHER(403, 4300, "권한이 없습니다"),
    CHAT_ROOM_NOT_FOUND(404, 4400, "채팅방을 찾을 수 없습니다"),
    MESSAGE_NOT_FOUND(404, 4401, "메시지를 찾을 수 없습니다"),
    // 영구 퇴장한 구매자가 같은 상품으로 채팅방 생성을 다시 요청한 경우
    CHAT_ROOM_ALREADY_LEFT(409, 4090, "이미 나간 채팅방입니다"),
    MESSAGE_SEND_LOCKED(429, 9000, "메시지 전송이 잠시 제한되었습니다"),
    TRANSLATION_LOCKED(429, 9001, "메시지 번역이 잠시 제한되었습니다"),
    PRODUCT_LOOKUP_FAILED(502, 5020, "상품 정보를 확인하지 못했습니다"),
    TRANSLATION_FAILED(502, 5021, "메시지 번역에 실패했습니다"),
    MEDIA_UPLOAD_FAILED(502, 5022, "채팅 미디어 업로드 URL을 발급하지 못했습니다"),
    MEDIA_STORAGE_NOT_CONFIGURED(503, 5030, "채팅 미디어 저장소가 설정되지 않았습니다"),
    FEATURE_NOT_READY(501, 5100, "DB 연동 전 단계입니다. 곧 제공됩니다"),
    INTERNAL_SERVER_ERROR(500, 5000, "서버 내부 오류입니다");

    private final int httpStatus;
    private final int code;
    private final String message;

    ErrorCode(int httpStatus, int code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
