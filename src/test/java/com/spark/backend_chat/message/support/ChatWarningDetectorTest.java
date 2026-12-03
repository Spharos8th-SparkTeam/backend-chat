package com.spark.backend_chat.message.support;

import com.spark.backend_chat.message.enums.WarningCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatWarningDetectorTest {

    @Test
    void residentIdWithHyphen_isPersonalInfo() {
        assertThat(ChatWarningDetector.detect("제 주민등록번호는 900101-1234567 입니다"))
                .isEqualTo(WarningCode.PERSONAL_INFO);
    }

    @Test
    void residentIdWithoutHyphen_isPersonalInfo() {
        assertThat(ChatWarningDetector.detect("9001011234567"))
                .isEqualTo(WarningCode.PERSONAL_INFO);
    }

    @Test
    void shorterOrLongerDigits_areNotResidentId() {
        assertThat(ChatWarningDetector.detect("주문번호 123456789012")).isNull();
        assertThat(ChatWarningDetector.detect("12345678901234")).isNull();
        assertThat(ChatWarningDetector.detect("12345")).isNull();
    }
}
