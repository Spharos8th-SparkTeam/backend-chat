package com.spark.backend_chat.common.media;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "chat.media.s3")
public class ChatMediaProperties {

    /**
     * 비어 있으면 업로드 URL 발급을 거절한다.
     */
    private String bucket = "";

    private String region = "ap-northeast-2";

    private int uploadExpireSeconds = 300;

    /** 사진(png/jpg/jpeg) 최대 바이트. 기본 10MB */
    private long maxImageBytes = 10L * 1024 * 1024;

    /** 동영상(mp4/mov) 최대 바이트. 기본 100MB */
    private long maxVideoBytes = 100L * 1024 * 1024;
}
