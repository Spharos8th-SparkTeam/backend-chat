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
}
