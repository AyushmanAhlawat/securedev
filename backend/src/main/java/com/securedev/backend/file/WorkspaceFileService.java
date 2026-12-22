package com.securedev.backend.file;

import com.securedev.backend.file.dto.FileNode;

import java.util.List;

/**
 * Lists files and folders inside a workspace.
 * Controllers depend on this interface, not on the implementation.
 */
public interface WorkspaceFileService {

    /**
     * Lists ONE level of a workspace folder (no recursion).
     *
     * @param workspaceId  id of the workspace
     * @param relativePath folder path relative to the workspace root;
     *                     null or blank means the root
     * @return folders first, then files, each sorted by name; ".git" is hidden
     * @throws org.springframework.web.server.ResponseStatusException
     *         400 if the path is unsafe (absolute, "../", escaping symlink) or not a folder,
     *         404 if the workspace or folder does not exist
     */
    List<FileNode> listFiles(String workspaceId, String relativePath);
}