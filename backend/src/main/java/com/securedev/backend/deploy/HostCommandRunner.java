package com.securedev.backend.deploy;

import java.time.Duration;
import java.util.List;

/** J1: runs a host program by argv (never through a shell), with a time limit; the output is capped. */
public interface HostCommandRunner {

    record HostCommandResult(int exitCode, String output) {
        public boolean succeeded() {
            return exitCode == 0;
        }
    }

    HostCommandResult run(List<String> command, Duration timeout);
}
