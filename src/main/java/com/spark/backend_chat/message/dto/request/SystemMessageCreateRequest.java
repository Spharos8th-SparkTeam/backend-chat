package com.spark.backend_chat.message.dto.request;

import com.spark.backend_chat.message.enums.SystemCode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class SystemMessageCreateRequest {

    @NotNull
    private SystemCode systemCode;

    @NotNull
    private UUID purchaseId;

    @Size(max = 2000)
    private String content;
}
