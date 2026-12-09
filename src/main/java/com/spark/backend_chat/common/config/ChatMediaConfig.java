package com.spark.backend_chat.common.config;

import com.spark.backend_chat.common.media.ChatMediaProperties;
import com.spark.backend_chat.common.media.ChatMediaStorage;
import com.spark.backend_chat.common.media.DisabledChatMediaStorage;
import com.spark.backend_chat.common.media.S3ChatMediaStorage;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration
@EnableConfigurationProperties(ChatMediaProperties.class)
public class ChatMediaConfig {

    @Bean(destroyMethod = "close")
    public S3Presigner s3Presigner(ChatMediaProperties properties) {
        return S3Presigner.builder()
                .region(Region.of(properties.getRegion()))
                .build();
    }

    @Bean
    public ChatMediaStorage chatMediaStorage(ChatMediaProperties properties, S3Presigner s3Presigner) {
        if (properties.getBucket() == null || properties.getBucket().isBlank()) {
            return new DisabledChatMediaStorage();
        }
        return new S3ChatMediaStorage(properties, s3Presigner);
    }
}
