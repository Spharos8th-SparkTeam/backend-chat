package com.spark.backend_chat.message.websocket;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration
class RoomSubscriptionGuardConfig {

    @Bean(destroyMethod = "shutdown")
    ExecutorService roomSubscriptionGuardExecutor() {
        return Executors.newSingleThreadExecutor((runnable) -> {
            Thread thread = new Thread(runnable, "room-subscription-guard");
            thread.setDaemon(true);
            return thread;
        });
    }
}
