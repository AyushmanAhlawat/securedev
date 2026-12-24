package com.securedev.backend.testgate;

/** Feature T: the definition test runs use, with its version (a run counts for the gate only on the current one). */
public record ConfirmedTestDefinition(int version, TestDefinition definition) {
}
