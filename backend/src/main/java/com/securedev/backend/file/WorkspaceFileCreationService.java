package com.securedev.backend.file;

import com.securedev.backend.file.dto.FileContentResponse;
import com.securedev.backend.file.dto.FileNode;

/**
 * Feature C2: new files and folders through the API, with exactly the checks of a save. Never overwrites: an
 * existing path is 409. Missing parent folders are created (each one writable for the user).
 */
public interface WorkspaceFileCreationService {

    /** @param content text (null = empty file); same rules as a save */
    FileContentResponse createFile(String workspaceId, String relativePath, String content);

    FileNode createFolder(String workspaceId, String relativePath);
}
