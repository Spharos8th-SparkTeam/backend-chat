package com.spark.backend_chat.message.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class MediaUploadUrlRequest {

    @NotBlank
    @Size(max = 255)
    private String fileName;

    @NotBlank
    @Size(max = 100)
    private String contentType;

    /** 실제 업로드할 바이트 수. presigned PUT의 Content-Length와 같아야 한다. */
    @NotNull
    @Min(1)
    @Max(104857600L) // 100MB 상한(동영상 기본 max와 동일). 타입별 한도는 서비스에서 재검증
    private Long fileSize;
}
