package com.securedev.backend.preview;

import java.time.Duration;

/** The app's preview settings, for unit tests. */
final class TestPreviewProperties {

    private TestPreviewProperties() {
    }

    static PreviewProperties defaults() {
        return new PreviewProperties(8081, "127.0.0.1", "preview.localhost", "http", 8081, false, Duration.ofSeconds(30),
                Duration.ofHours(8), 3, 10_485_760L, Duration.ofSeconds(60), Duration.ofMinutes(30), 200, 1000,
                52_428_800L, Duration.ofMinutes(10), false, "securedev-preview-gateway:1", "preview-gateway",
                "securedev-preview-edge", "target/test-preview-gateway", 1.0, 268_435_456L, 256);
    }
}
