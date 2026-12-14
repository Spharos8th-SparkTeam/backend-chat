package com.spark.backend_chat.common.media;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatObjectKeyPolicyTest {

    private final ChatObjectKeyPolicy policy = new ChatObjectKeyPolicy("chat", "https://cdn.example.com");

    @Test
    void requireObjectKey_acceptsMatchingContract() {
        String key = "chat/" + UUID.randomUUID() + ".JPEG";

        assertThat(policy.requireObjectKey(key)).isEqualTo(key);
        assertThat(policy.extensionOf(key)).isEqualTo("jpeg");
        assertThat(policy.toMediaUrls(List.of(key)))
                .containsExactly("https://cdn.example.com/" + key);
    }

    @Test
    void requireObjectKey_rejectsWrongShapePrefixAndPathTricks() {
        UUID memberId = UUID.randomUUID();
        String fileUuid = UUID.randomUUID().toString();

        assertThatThrownBy(() -> policy.requireObjectKey("chat/" + memberId + "/" + fileUuid + ".png"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> policy.requireObjectKey("chat/not-a-uuid.png"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> policy.requireObjectKey("product/" + fileUuid + ".png"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> policy.requireObjectKey("chat/../" + fileUuid + ".png"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    void toMediaUrls_emptyWithoutBaseUrl() {
        ChatObjectKeyPolicy withoutBase = new ChatObjectKeyPolicy("chat", "");
        assertThat(withoutBase.toMediaUrls(List.of("chat/" + UUID.randomUUID() + ".png"))).isEmpty();
    }
}
