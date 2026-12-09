package com.spark.backend_chat.message.websocket;

import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.config.SimpleBrokerRegistration;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSocketConfigTest {

    @Test
    void configureMessageBroker_preservesPublishOrder() {
        StompAuthChannelInterceptor interceptor = mock(StompAuthChannelInterceptor.class);
        MessageBrokerRegistry registry = mock(MessageBrokerRegistry.class);
        when(registry.setPreservePublishOrder(anyBoolean())).thenReturn(registry);
        when(registry.enableSimpleBroker(any(), any())).thenReturn(mock(SimpleBrokerRegistration.class));
        when(registry.setUserDestinationPrefix(any())).thenReturn(registry);

        new WebSocketConfig(interceptor).configureMessageBroker(registry);

        verify(registry).setPreservePublishOrder(true);
        verify(registry).enableSimpleBroker("/topic", "/queue");
        verify(registry).setUserDestinationPrefix("/user");
    }
}
