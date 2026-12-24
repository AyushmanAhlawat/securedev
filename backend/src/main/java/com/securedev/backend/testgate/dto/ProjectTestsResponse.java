package com.securedev.backend.testgate.dto;

import java.time.Instant;
import java.util.List;

/**
 * Feature T: a project's tests as the Tests section shows them. {@code gateMode} is what applies now (OFF until a
 * definition is confirmed; then the chosen mode, REQUIRED if none was chosen); {@code gateModeSetting} is the choice.
 */
public record ProjectTestsResponse(Long sharedProjectId, TestDefinitionView confirmed, TestDefinitionView proposed,
                                   String gateMode, String gateModeSetting, boolean canManage, boolean canBypass) {

    /** {@code version} only on the confirmed one; {@code problems} only on a refused proposal. */
    public record TestDefinitionView(List<String> commands, String folder, int timeoutMinutes, Integer version,
                                     String source, Instant confirmedAt, Instant updatedAt, List<String> problems) {
    }
}
