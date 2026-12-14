package com.spark.backend_chat.common.client;

import java.util.UUID;

public interface ProductClient {

    ProductSnapshot getProduct(UUID productId);
}
