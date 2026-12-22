package com.securedev.backend.toolchain;

import java.util.Set;
import java.util.regex.Pattern;

/** The tools SecureDev supports, all from mise's built-in registry (no plugins, no other backends). */
public final class ToolchainToolNames {

    public static final Set<String> SUPPORTED_TOOLS = Set.of("node", "pnpm", "yarn", "rust");
    public static final String RUST = "rust";
    public static final String STABLE_CHANNEL = "stable";

    /** "22", "22.11" or "22.11.0" (or "stable" for rust): what owners and repo files may ask for. */
    public static final Pattern REQUESTED_VERSION_PATTERN = Pattern.compile("^[0-9]{1,4}(\\.[0-9]{1,4}){0,2}$");
    /** What gets installed: always exact. */
    public static final Pattern EXACT_VERSION_PATTERN = Pattern.compile("^[0-9]{1,4}\\.[0-9]{1,4}\\.[0-9]{1,4}$");

    private ToolchainToolNames() {
    }

    public static boolean isSupportedTool(String toolName) {
        return toolName != null && SUPPORTED_TOOLS.contains(toolName);
    }

    public static boolean isValidRequestedVersion(String toolName, String requestedVersion) {
        if (requestedVersion == null) {
            return false;
        }
        return REQUESTED_VERSION_PATTERN.matcher(requestedVersion).matches()
                || (RUST.equals(toolName) && STABLE_CHANNEL.equals(requestedVersion));
    }
}
