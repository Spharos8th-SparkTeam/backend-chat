package com.spark.backend_chat.common.client;

import java.math.BigDecimal;
import java.util.UUID;

public record ProductSnapshot(
        UUID productId,
        String title,
        BigDecimal price,
        UUID sellerId,
        String status,
        String thumbnailFileName
) {
}
