package com.spark.backend_chat.common.media;

import java.time.Duration;

public interface ChatMediaStorage {

    boolean isConfigured();

    String createUploadUrl(String objectKey, String contentType, long contentLength, Duration expireAfter);
}
