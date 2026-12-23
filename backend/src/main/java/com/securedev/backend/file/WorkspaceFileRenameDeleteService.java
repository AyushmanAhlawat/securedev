package com.securedev.backend.file;

import com.securedev.backend.file.dto.FileDeletedResponse;
import com.securedev.backend.file.dto.FileNode;

/**
 * Feature C2 Part 3: rename (move) and delete files and folders, with a create's rules for both paths, inside the
 * workspace container through the file helper.
 */
public interface WorkspaceFileRenameDeleteService {

    /** 409 when the new path exists (never replaced); 400 for a link anywhere or a folder into itself. */
    FileNode renamePath(String workspaceId, String fromRelativePath, String toRelativePath);

    /** A non-empty folder only with recursive (409 otherwise); at most {@link WorkspaceFileRenameDeleteServiceImpl#MAX_DELETED_ENTRIES}. */
    FileDeletedResponse deletePath(String workspaceId, String relativePath, boolean recursive);
}
