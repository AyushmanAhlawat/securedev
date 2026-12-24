package com.securedev.backend.testgate;

/** Feature T: REPOSITORY = the test section of .securedev/services.yaml; DETECTED = from the build files; MANUAL = typed in. */
public enum TestDefinitionSource {
    REPOSITORY,
    DETECTED,
    MANUAL
}
