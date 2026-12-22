package com.securedev.backend.toolchain;

/**
 * Reads ONLY the tool versions of a repo's mise config. Everything that could run code or reach the
 * network is ignored or refused: [env], [tasks], hooks, settings, plugins, backends (asdf:, ubi:, npm:, ...),
 * URLs, paths, and any tool outside node / pnpm / yarn / rust.
 */
public interface MiseToolsFileReader {

    /** mise.toml, .mise.toml, .tool-versions (in this order of priority). */
    java.util.List<String> SUPPORTED_FILE_NAMES = java.util.List.of("mise.toml", ".mise.toml", ".tool-versions");

    int MAX_FILE_BYTES = 64 * 1024;

    /**
     * @param fileName one of {@link #SUPPORTED_FILE_NAMES}
     * @throws MiseToolsFileRejectedException over 64 KB or an unknown file name (fixed message)
     */
    MiseToolsFile readMiseToolsFile(String fileName, String fileContent);
}
