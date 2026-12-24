package com.securedev.backend.toolchain;

import java.util.Set;
import java.util.regex.Pattern;

/** The tools SecureDev supports, all from mise's built-in registry (no plugins, no other backends). */
public final class ToolchainToolNames {

    /** T-G1: java (Temurin) and maven come from SecureDev's pinned lock (PinnedToolchains), not "the newest". */
    public static final Set<String> SUPPORTED_TOOLS = Set.of("node", "pnpm", "yarn", "rust", "java", "maven");
    public static final String RUST = "rust";
    public static final String JAVA = "java";
    public static final String MAVEN = "maven";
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

    /**
     * What repo files write, in SecureDev's form: java "temurin-21", "21.0.2" or "21" → "21" (Temurin, by major);
     * maven "3.9.16" → "3.9". Other tools unchanged.
     */
    public static String normalizeRequestedVersion(String toolName, String requestedVersion) {
        if (requestedVersion == null) {
            return null;
        }
        String version = requestedVersion.strip();
        if (JAVA.equals(toolName)) {
            return version.replaceFirst("^temurin-", "").replaceFirst("^([0-9]{1,3})(\\..*)?$", "$1");
        }
        if (MAVEN.equals(toolName)) {
            return version.replaceFirst("^([0-9]{1,3}\\.[0-9]{1,3})(\\..*)?$", "$1");
        }
        return version;
    }

    public static boolean isValidRequestedVersion(String toolName, String requestedVersion) {
        if (requestedVersion == null) {
            return false;
        }
        return REQUESTED_VERSION_PATTERN.matcher(requestedVersion).matches()
                || (RUST.equals(toolName) && STABLE_CHANNEL.equals(requestedVersion));
    }
}
