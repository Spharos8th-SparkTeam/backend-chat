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
    void requireOwnedObjectKey_acceptsMatchingContract() {
        UUID memberId = UUID.randomUUID();
        String key = "chat/" + memberId + "/" + UUID.randomUUID() + ".JPEG";

        assertThat(policy.requireOwnedObjectKey(key, memberId.toString())).isEqualTo(key);
        assertThat(policy.extensionOf(key)).isEqualTo("jpeg");
        assertThat(policy.toMediaUrls(List.of(key)))
                .containsExactly("https://cdn.example.com/" + key);
    }

    @Test
    void requireOwnedObjectKey_rejectsForeignPrefixAndPathTricks() {
        UUID memberId = UUID.randomUUID();

        assertThatThrownBy(() -> policy.requireOwnedObjectKey(
                "chat/" + UUID.randomUUID() + "/" + UUID.randomUUID() + ".png",
                memberId.toString()
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> policy.requireOwnedObjectKey(
                "chat/" + memberId + "/not-a-uuid.png",
                memberId.toString()
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> policy.requireOwnedObjectKey(
                "chat/" + UUID.randomUUID() + ".png",
                memberId.toString()
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> policy.requireOwnedObjectKey(
                "chat/" + memberId + "/../" + UUID.randomUUID() + ".png",
                memberId.toString()
        ))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    void toMediaUrls_emptyWithoutBaseUrl() {
        ChatObjectKeyPolicy withoutBase = new ChatObjectKeyPolicy("chat", "");
        assertThat(withoutBase.toMediaUrls(List.of("chat/a/b.png"))).isEmpty();
    }
}
