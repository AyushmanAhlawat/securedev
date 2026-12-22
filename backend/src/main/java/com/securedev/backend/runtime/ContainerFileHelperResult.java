package com.securedev.backend.runtime;

/**
 * Feature C2: one run of the file helper. stdout only (its stderr is never kept).
 *
 * @param outputTruncated stdout was longer than the limit (the rest was dropped)
 * @param timedOut        it ran longer than the time limit and was stopped
 */
public record ContainerFileHelperResult(int exitCode, byte[] standardOutput, boolean outputTruncated, boolean timedOut) {
}
