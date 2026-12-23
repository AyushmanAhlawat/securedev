package com.securedev.backend.file;

import com.securedev.backend.file.dto.FileDeletedResponse;
import com.securedev.backend.file.dto.FileNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/files")
public class WorkspaceFileController {

    private final WorkspaceFileService workspaceFileService;
    private final WorkspaceFileCreationService workspaceFileCreationService;
    private final WorkspaceFileRenameDeleteService workspaceFileRenameDeleteService;

    public WorkspaceFileController(WorkspaceFileService workspaceFileService,
                                   WorkspaceFileCreationService workspaceFileCreationService,
                                   WorkspaceFileRenameDeleteService workspaceFileRenameDeleteService) {
        this.workspaceFileService = workspaceFileService;
        this.workspaceFileCreationService = workspaceFileCreationService;
        this.workspaceFileRenameDeleteService = workspaceFileRenameDeleteService;
    }

    /**
     * Feature C2 Part 3. POST /api/v1/workspaces/{workspaceId}/files/rename?from=src/a.js&to=src/lib/b.js
     * 200 with the moved file or folder; 409 if the new path exists (never replaced); the new path's folder must exist.
     */
    @PostMapping("/rename")
    public ResponseEntity<FileNode> renameWorkspacePath(
            @PathVariable String workspaceId,
            @RequestParam(name = "from") String fromRelativePath,
            @RequestParam(name = "to") String toRelativePath
    ) {
        return WorkspaceFileResponseHeaders.okWithoutCaching(
                workspaceFileRenameDeleteService.renamePath(workspaceId, fromRelativePath, toRelativePath));
    }

    /**
     * Feature C2 Part 3. DELETE /api/v1/workspaces/{workspaceId}/files?path=src/old&recursive=true
     * A file or an empty folder; a folder with entries only with recursive=true (409 otherwise).
     */
    @DeleteMapping
    public ResponseEntity<FileDeletedResponse> deleteWorkspacePath(
            @PathVariable String workspaceId,
            @RequestParam(name = "path") String relativePath,
            @RequestParam(name = "recursive", defaultValue = "false") boolean recursive
    ) {
        return WorkspaceFileResponseHeaders.okWithoutCaching(
                workspaceFileRenameDeleteService.deletePath(workspaceId, relativePath, recursive));
    }

    /**
     * Feature C2. POST /api/v1/workspaces/{workspaceId}/files/folders?path=src/components
     * 201; missing parents are created too; 409 if the path exists. (An empty folder is not a git change.)
     */
    @PostMapping("/folders")
    public ResponseEntity<FileNode> createWorkspaceFolder(
            @PathVariable String workspaceId,
            @RequestParam(name = "path") String relativePath
    ) {
        return WorkspaceFileResponseHeaders.createdWithoutCaching(
                workspaceFileCreationService.createFolder(workspaceId, relativePath), null);
    }

    /**
     * GET /api/v1/workspaces/{workspaceId}/files?path=src/main
     * Lists one level of the folder; no "path" means the workspace root.
     */
    @GetMapping
    public ResponseEntity<List<FileNode>> listWorkspaceFiles(
            @PathVariable String workspaceId,
            @RequestParam(name = "path", required = false) String relativePath
    ) {
        List<FileNode> fileNodes =
                workspaceFileService.listFiles(workspaceId, relativePath);
        return WorkspaceFileResponseHeaders.okWithoutCaching(fileNodes);
    }
}