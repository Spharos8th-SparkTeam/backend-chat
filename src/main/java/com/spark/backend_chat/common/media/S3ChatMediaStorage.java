package com.spark.backend_chat.common.media;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.time.Duration;

@Slf4j
public class S3ChatMediaStorage implements ChatMediaStorage {

    private final ChatMediaProperties properties;
    private final S3Presigner presigner;

    public S3ChatMediaStorage(ChatMediaProperties properties, S3Presigner presigner) {
        this.properties = properties;
        this.presigner = presigner;
    }

    @Override
    public boolean isConfigured() {
        return properties.getBucket() != null && !properties.getBucket().isBlank();
    }

    @Override
    public String createUploadUrl(
            String objectKey,
            String contentType,
            long contentLength,
            Duration expireAfter
    ) {
        if (!isConfigured()) {
            throw new BusinessException(ErrorCode.MEDIA_STORAGE_NOT_CONFIGURED);
        }
        try {
            PutObjectRequest objectRequest = PutObjectRequest.builder()
                    .bucket(properties.getBucket().trim())
                    .key(objectKey)
                    .contentType(contentType)
                    .contentLength(contentLength)
                    .build();
            PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                    .signatureDuration(expireAfter)
                    .putObjectRequest(objectRequest)
                    .build();
            return presigner.presignPutObject(presignRequest).url().toString();
        } catch (RuntimeException ex) {
            log.warn("S3 upload URL 발급 실패. key={}", objectKey, ex);
            throw new BusinessException(ErrorCode.MEDIA_UPLOAD_FAILED);
        }
    }
}
