package com.securedev.backend.toolchain;

import java.util.List;
import java.util.Map;

/**
 * What a mise.toml / .tool-versions asks for, after filtering.
 *
 * @param requestedVersions supported tool → requested version (e.g. node → "22"), in file order
 * @param rejectedEntries   tool names that were skipped (unsupported tool, plugin/backend syntax, odd version),
 *                          already reduced to safe characters
 */
public record MiseToolsFile(Map<String, String> requestedVersions, List<String> rejectedEntries) {

    public MiseToolsFile {
        requestedVersions = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(requestedVersions));
        rejectedEntries = List.copyOf(rejectedEntries);
    }
}
