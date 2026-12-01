package com.spark.backend_chat.message.document;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.Instant;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageTranslation {

    @Field("language")
    private String language;

    @Field("text")
    private String text;

    @Field("provider")
    private String provider;

    @Field("translated_at")
    private Instant translatedAt;
}
