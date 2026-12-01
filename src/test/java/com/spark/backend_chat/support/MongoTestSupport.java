package com.spark.backend_chat.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 개발 DB({@code respark_chat})와 분리된 테스트 Mongo URI를 주입한다.
 * <p>
 * 우선순위: 환경변수 {@code TEST_MONGODB_URI} → 시스템 프로퍼티 {@code TEST_MONGODB_URI}
 * → 기본값 {@code mongodb://localhost:27017/respark_chat_test}
 */
public abstract class MongoTestSupport {

    private static final String DEFAULT_TEST_MONGODB_URI =
            "mongodb://localhost:27017/respark_chat_test";

    @DynamicPropertySource
    static void registerMongoProperties(DynamicPropertyRegistry registry) {
        registry.add("MONGODB_URI", MongoTestSupport::resolveTestMongoUri);
        registry.add("SERVER_PORT", () -> "0");
    }

    static String resolveTestMongoUri() {
        String fromEnv = System.getenv("TEST_MONGODB_URI");
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        String fromProperty = System.getProperty("TEST_MONGODB_URI");
        if (fromProperty != null && !fromProperty.isBlank()) {
            return fromProperty;
        }
        return DEFAULT_TEST_MONGODB_URI;
    }
}
