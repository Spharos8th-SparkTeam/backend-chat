package com.spark.backend_chat.message.dto.response;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class MediaUploadUrlResponse {

    private String uploadUrl;
    private String mediaKey;
    private String contentType;
    private long fileSize;
    private int expiresInSeconds;
}
