package com.spark.backend_chat.common.media;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;

import java.time.Duration;

public class DisabledChatMediaStorage implements ChatMediaStorage {

    @Override
    public boolean isConfigured() {
        return false;
    }

    @Override
    public String createUploadUrl(
            String objectKey,
            String contentType,
            long contentLength,
            Duration expireAfter
    ) {
        throw new BusinessException(ErrorCode.MEDIA_STORAGE_NOT_CONFIGURED);
    }
}
