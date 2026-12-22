package com.securedev.backend.runtime;

/**
 * @param standardOutput stdout only (capped); stderr is dropped because it may echo URLs and paths
 */
public record OneShotContainerResult(int exitCode, String standardOutput) {

    public boolean succeeded() {
        return exitCode == 0;
    }
}
