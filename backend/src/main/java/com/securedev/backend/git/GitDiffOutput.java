package com.securedev.backend.git;

/**
 * Text of `git diff`.
 *
 * @param truncated true if the diff was larger than the limit and was cut
 */
public record GitDiffOutput(
        String diffText,
        boolean truncated
) {
}
