package com.spark.backend_chat.common.client;

import java.util.Comparator;
import java.util.List;

final class ProductThumbnailPicker {

    private ProductThumbnailPicker() {
    }

    static String pick(List<? extends MediaRef> medias) {
        if (medias == null || medias.isEmpty()) {
            return null;
        }
        return medias.stream()
                .filter(media -> media.fileName() != null && !media.fileName().isBlank())
                .min(Comparator.comparingInt(media -> media.sortOrder() == null ? Integer.MAX_VALUE : media.sortOrder()))
                .map(MediaRef::fileName)
                .orElse(null);
    }

    interface MediaRef {
        String fileName();

        Integer sortOrder();
    }
}
