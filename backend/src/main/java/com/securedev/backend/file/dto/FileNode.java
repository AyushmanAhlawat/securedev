package com.securedev.backend.file.dto;

import com.securedev.backend.file.FileType;

/**
 * One entry (file or folder) in the workspace file explorer.
 *
 * @param name file or folder name, e.g. "App.java"
 * @param type FILE or DIRECTORY
 * @param path path relative to the workspace root, e.g. "src/main/App.java"
 *             (never an absolute server path, so the server layout is not exposed)
 */
public record FileNode(
        String name,
        FileType type,
        String path
) {
}