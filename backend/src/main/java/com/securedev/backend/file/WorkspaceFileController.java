package com.securedev.backend.file;

import com.securedev.backend.file.dto.FileNode;
import org.springframework.http.ResponseEntity;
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

    public WorkspaceFileController(WorkspaceFileService workspaceFileService,
                                   WorkspaceFileCreationService workspaceFileCreationService) {
        this.workspaceFileService = workspaceFileService;
        this.workspaceFileCreationService = workspaceFileCreationService;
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