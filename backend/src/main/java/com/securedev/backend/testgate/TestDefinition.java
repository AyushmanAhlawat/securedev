package com.securedev.backend.testgate;

import java.util.List;

/**
 * Feature T: a project's test commands after validation. They run one after another as "dev" in the workspace
 * (in {@code workingFolder}, relative to the workspace; null = the workspace itself), within one overall time limit.
 * The commands are never logged or audited (only their count).
 */
public record TestDefinition(List<String> commands, String workingFolder, int timeoutSeconds) {

    public TestDefinition {
        commands = commands == null ? List.of() : List.copyOf(commands);
    }

    @Override
    public String toString() {
        return "TestDefinition[" + commands.size() + " commands, timeout " + timeoutSeconds + "s]";
    }
}
