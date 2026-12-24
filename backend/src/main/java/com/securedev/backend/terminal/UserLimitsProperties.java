package com.securedev.backend.terminal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * J1: per-user caps across all of a user's workspaces ({@code securedev.limits.*}); 0 = no cap.
 *
 * @param maxRunningWorkspacesPerUser workspace containers one user may have running at once
 * @param maxTerminalsPerUser         terminals one user may have open at once (each workspace also has its own cap)
 */
@ConfigurationProperties(prefix = "securedev.limits")
public record UserLimitsProperties(
        @DefaultValue("3") int maxRunningWorkspacesPerUser,
        @DefaultValue("6") int maxTerminalsPerUser
) {

    public static UserLimitsProperties none() {
        return new UserLimitsProperties(0, 0);
    }
}
