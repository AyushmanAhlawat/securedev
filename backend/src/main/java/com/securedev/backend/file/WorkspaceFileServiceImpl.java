package com.securedev.backend.file;

import com.securedev.backend.file.dto.FileNode;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;

@Service
public class WorkspaceFileServiceImpl implements WorkspaceFileService {

    /** Folders first, then files; each group sorted by name (case-insensitive). */
    private static final Comparator<FileNode> FILE_NODE_ORDER =
            Comparator.comparing((FileNode node) -> node.type() != FileType.DIRECTORY)
                    .thenComparing(FileNode::name, String.CASE_INSENSITIVE_ORDER);

    private final WorkspacePathResolver workspacePathResolver;
    /** Feature C2: the folder is read inside the workspace container, never on the host. */
    private final WorkspaceFileHelper workspaceFileHelper;

    public WorkspaceFileServiceImpl(WorkspacePathResolver workspacePathResolver, WorkspaceFileHelper workspaceFileHelper) {
        this.workspacePathResolver = workspacePathResolver;
        this.workspaceFileHelper = workspaceFileHelper;
    }

    @Override
    public List<FileNode> listFiles(String workspaceId, String relativePath) {

        WorkspaceAccessContext workspaceAccessContext = workspacePathResolver.resolveWorkspaceAccess(workspaceId);
        String requestedPath = workspacePathResolver.requireReadablePath(workspaceAccessContext, relativePath);

        WorkspaceFileHelper.FolderListing folderListing;
        try {
            folderListing = workspaceFileHelper.listFolder(workspaceAccessContext, requestedPath);
        } catch (WorkspaceFileHelperException helperAnswer) {
            throw helperAnswer.toResponse("Could not read folder");
        }
        // Through a link inside the workspace: where it really is must be visible too.
        workspacePathResolver.requireReadableResolvedPath(workspaceAccessContext, folderListing.resolvedPath());
        String folderPrefix = folderListing.resolvedPath().isEmpty() ? "" : folderListing.resolvedPath() + "/";

        return folderListing.entries().stream()
                .filter(entry -> !workspacePathResolver.isHiddenEntryName(entry.name()))
                // A link is listed as a file (never followed here); the path is workspace-relative, so no server path leaks.
                .map(entry -> new FileNode(entry.name(), entry.folder() ? FileType.DIRECTORY : FileType.FILE,
                        folderPrefix + entry.name()))
                // Members with a folder share only see that folder (and the folders leading to it)
                .filter(fileNode -> workspacePathResolver.isVisibleToMember(workspaceAccessContext, fileNode.path()))
                .sorted(FILE_NODE_ORDER)
                .toList();
    }
}
