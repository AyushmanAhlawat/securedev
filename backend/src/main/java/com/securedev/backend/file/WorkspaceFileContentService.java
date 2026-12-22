package com.securedev.backend.file;

import com.securedev.backend.file.dto.FileContentResponse;

/**
 * Reads and saves the content of ONE file inside a workspace.
 * There is intentionally no "download folder" or "read many files" method.
 */
public interface WorkspaceFileContentService {

    /**
     * Reads a text file.
     *
     * @param workspaceId  id of the workspace
     * @param relativePath file path relative to the workspace root, e.g. "src/App.java"
     * @throws org.springframework.web.server.ResponseStatusException
     *         400 if path is unsafe, a folder, or a binary file;
     *         404 if workspace or file does not exist
     */
    FileContentResponse readFileContent(String workspaceId, String relativePath);

    /**
     * Overwrites an EXISTING text file (creating new files comes later).
     *
     * @param workspaceId  id of the workspace
     * @param relativePath file path relative to the workspace root
     * @param newContent   full new text of the file
     * @return the saved file's content and metadata
     * @throws org.springframework.web.server.ResponseStatusException
     *         400 if path is unsafe, a folder, or content is null;
     *         404 if workspace or file does not exist
     */
    default FileContentResponse saveFileContent(String workspaceId, String relativePath, String newContent) {
        return saveFileContent(workspaceId, relativePath, newContent, null);
    }

    /**
     * Same, but only if the file is still at expectedVersion (null = no check). The check and the write run
     * under the workspace's git lock, so of two saves with the same version exactly one wins.
     *
     * @throws org.springframework.web.server.ResponseStatusException 409 "File changed since you opened it"
     *         (file untouched) if the version differs
     */
    FileContentResponse saveFileContent(String workspaceId, String relativePath, String newContent,
                                        String expectedVersion);
}