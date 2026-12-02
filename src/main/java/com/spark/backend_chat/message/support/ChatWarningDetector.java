package com.spark.backend_chat.message.support;

import com.spark.backend_chat.message.enums.WarningCode;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class ChatWarningDetector {

    private static final Pattern PHONE = Pattern.compile("01[016789]-?\\d{3,4}-?\\d{4}");
    // 앞뒤가 숫자가 아닌 주민등록번호. 더 짧거나 긴 숫자열에는 걸리지 않는다.
    private static final Pattern RESIDENT_ID = Pattern.compile("(?<!\\d)\\d{6}-?\\d{7}(?!\\d)");
    private static final List<String> PERSONAL_INFO_KEYWORDS = List.of(
            "주민등록",
            "주민번호",
            "여권번호"
    );
    private static final List<String> EXTERNAL_PAYMENT_KEYWORDS = List.of(
            "계좌번호",
            "계좌이체",
            "계좌 이체",
            "송금",
            "카카오페이",
            "카카오 페이",
            "토스페이",
            "토스 페이",
            "paypal",
            "페이팔"
    );

    private ChatWarningDetector() {
    }

    public static WarningCode detect(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        String normalized = body.toLowerCase(Locale.ROOT);
        if (containsAny(normalized, PERSONAL_INFO_KEYWORDS)
                || PHONE.matcher(normalized).find()
                || RESIDENT_ID.matcher(body).find()) {
            return WarningCode.PERSONAL_INFO;
        }
        if (containsAny(normalized, EXTERNAL_PAYMENT_KEYWORDS)) {
            return WarningCode.EXTERNAL_PAYMENT;
        }
        return null;
    }

    private static boolean containsAny(String body, List<String> keywords) {
        for (String keyword : keywords) {
            if (body.contains(keyword)) {
                return true;
            }
        }
        return false;
    }
}
