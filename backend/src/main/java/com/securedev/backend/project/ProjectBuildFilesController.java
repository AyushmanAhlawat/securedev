package com.securedev.backend.project;

import com.securedev.backend.project.dto.ProjectBuildFilesResponse;
import com.securedev.backend.project.dto.UpdateProjectBuildFilesRequest;
import com.securedev.backend.user.CurrentUserProvider;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET: any member. PUT: owner only. */
@RestController
@RequestMapping("/api/v1/projects/{sharedProjectId}/build-files")
public class ProjectBuildFilesController {

    private final ProjectBuildFilesService projectBuildFilesService;
    private final CurrentUserProvider currentUserProvider;

    public ProjectBuildFilesController(ProjectBuildFilesService projectBuildFilesService,
                                       CurrentUserProvider currentUserProvider) {
        this.projectBuildFilesService = projectBuildFilesService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public ProjectBuildFilesResponse getProjectBuildFiles(@PathVariable Long sharedProjectId) {
        return projectBuildFilesService.getProjectBuildFiles(currentUserProvider.getCurrentUserAccountId(), sharedProjectId);
    }

    /** PUT body: {"fileNames": ["package.json"]} */
    @PutMapping
    public ProjectBuildFilesResponse updateProjectBuildFiles(
            @PathVariable Long sharedProjectId,
            @Valid @RequestBody UpdateProjectBuildFilesRequest updateProjectBuildFilesRequest) {
        return projectBuildFilesService.updateProjectBuildFiles(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId, updateProjectBuildFilesRequest);
    }
}
