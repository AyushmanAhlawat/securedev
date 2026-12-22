package com.securedev.backend.audit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Feature C2 (G4): paths in audits are capped at 256 characters and never carry control characters. */
class AuditedPathsTest {

    @Test
    void controlCharactersAreRemovedAndLongPathsCapped() {
        assertEquals("src/App.java", AuditedPaths.of("src/App.java"));
        assertEquals("src/fakeline.js", AuditedPaths.of("src/fake\nline\u0000.js\u007f"));
        assertEquals(256, AuditedPaths.of("a/".repeat(400)).length());
        assertEquals("", AuditedPaths.of(null));
    }
}
