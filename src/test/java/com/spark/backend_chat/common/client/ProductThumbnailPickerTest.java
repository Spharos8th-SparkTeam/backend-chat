package com.spark.backend_chat.common.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProductThumbnailPickerTest {

    @Test
    void pick_prefersLowestSortOrderAndSkipsBlank() {
        assertThat(ProductThumbnailPicker.pick(List.of(
                new Ref(" ", 0),
                new Ref("second.jpg", 2),
                new Ref("first.jpg", 1),
                new Ref(null, 0)
        ))).isEqualTo("first.jpg");
    }

    @Test
    void pick_nullOrEmpty_returnsNull() {
        assertThat(ProductThumbnailPicker.pick(null)).isNull();
        assertThat(ProductThumbnailPicker.pick(List.of())).isNull();
        assertThat(ProductThumbnailPicker.pick(List.of(new Ref("  ", 1)))).isNull();
    }

    private record Ref(String fileName, Integer sortOrder) implements ProductThumbnailPicker.MediaRef {
    }
}
