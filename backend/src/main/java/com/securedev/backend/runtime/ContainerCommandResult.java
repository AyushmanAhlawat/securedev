package com.securedev.backend.runtime;

/**
 * One command run inside a container.
 *
 * @param exitCode        the command's exit code (124 = stopped by the time limit, see timedOut)
 * @param output          stdout + stderr, at most the requested bytes (cut at a UTF-8 character boundary)
 * @param outputTruncated more was printed than kept
 * @param timedOut        the time limit ended it
 */
public record ContainerCommandResult(int exitCode, String output, boolean outputTruncated, boolean timedOut) {

    public boolean succeeded() {
        return exitCode == 0 && !timedOut;
    }

    /** Never the output (it may contain anything the command printed). */
    @Override
    public String toString() {
        return "ContainerCommandResult[exit " + exitCode + (timedOut ? ", timed out" : "") + "]";
    }
}
