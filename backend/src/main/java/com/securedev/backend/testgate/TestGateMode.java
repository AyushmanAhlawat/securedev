package com.securedev.backend.testgate;

/** Feature T: what a push / pull request needs. OFF: nothing; WARN: allowed but recorded; REQUIRED: passing tests. */
public enum TestGateMode {
    OFF,
    WARN,
    REQUIRED
}
