package com.spark.backend_chat.message.document;

import com.spark.backend_chat.message.enums.MediaFileType;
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
public class MessageMedia {

    @Field("object_key")
    private String objectKey;

    @Field("file_type")
    private MediaFileType fileType;

    @Field("file_ext")
    private String fileExt;

    // null 은 용량 미확인이다. 1 은 실제 1바이트로만 저장한다.
    @Field(value = "file_size", write = Field.Write.ALWAYS)
    private Long fileSize;

    @Field("sort_order")
    private int sortOrder;

    @Field("purge_at")
    private Instant purgeAt;
}
