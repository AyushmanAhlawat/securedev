package com.securedev.backend.file;

import com.securedev.backend.file.dto.CreateFileRequest;
import com.securedev.backend.file.dto.FileContentResponse;
import com.securedev.backend.file.dto.SaveFileContentRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/files/content")
public class WorkspaceFileContentController {

    private final WorkspaceFileContentService workspaceFileContentService;
    private final WorkspaceFileCreationService workspaceFileCreationService;

    public WorkspaceFileContentController(WorkspaceFileContentService workspaceFileContentService,
                                          WorkspaceFileCreationService workspaceFileCreationService) {
        this.workspaceFileContentService = workspaceFileContentService;
        this.workspaceFileCreationService = workspaceFileCreationService;
    }

    /**
     * Feature C2. POST /api/v1/workspaces/{workspaceId}/files/content?path=src/New.java  body: {"content":"..."}.
     * 201 + ETag (send it as If-Match on the next save); 409 if the path exists (never overwrites).
     */
    @PostMapping
    public ResponseEntity<FileContentResponse> createWorkspaceFile(
            @PathVariable String workspaceId,
            @RequestParam(name = "path") String relativePath,
            @RequestBody(required = false) CreateFileRequest createFileRequest
    ) {
        FileContentResponse fileContentResponse = workspaceFileCreationService.createFile(
                workspaceId, relativePath, createFileRequest == null ? null : createFileRequest.content());
        return WorkspaceFileResponseHeaders.createdWithoutCaching(fileContentResponse,
                FileContentVersions.toEntityTag(fileContentResponse.version()));
    }

    /** GET /api/v1/workspaces/{workspaceId}/files/content?path=src/App.java */
    @GetMapping
    public ResponseEntity<FileContentResponse> readWorkspaceFileContent(
            @PathVariable String workspaceId,
            @RequestParam(name = "path") String relativePath
    ) {
        FileContentResponse fileContentResponse = workspaceFileContentService.readFileContent(workspaceId, relativePath);
        return WorkspaceFileResponseHeaders.okWithoutCaching(fileContentResponse,
                FileContentVersions.toEntityTag(fileContentResponse.version()));
    }

    /**
     * PUT /api/v1/workspaces/{workspaceId}/files/content?path=src/App.java  body: {"content":"..."}.
     * Optional If-Match: "&lt;version&gt;" (or "expectedVersion" in the body): 409 if the file changed meanwhile.
     */
    @PutMapping
    public ResponseEntity<FileContentResponse> saveWorkspaceFileContent(
            @PathVariable String workspaceId,
            @RequestParam(name = "path") String relativePath,
            @RequestHeader(name = "If-Match", required = false) String ifMatchHeader,
            @RequestBody SaveFileContentRequest saveFileContentRequest
    ) {
        FileContentResponse fileContentResponse = workspaceFileContentService.saveFileContent(
                workspaceId, relativePath, saveFileContentRequest.content(),
                FileContentVersions.expectedVersionOf(ifMatchHeader, saveFileContentRequest.expectedVersion()));
        return WorkspaceFileResponseHeaders.okWithoutCaching(fileContentResponse,
                FileContentVersions.toEntityTag(fileContentResponse.version()));
    }
}