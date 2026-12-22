package com.securedev.backend.toolchain;

import com.securedev.backend.toolchain.dto.ProjectToolchainsResponse;
import com.securedev.backend.toolchain.dto.UpdateProjectToolchainsRequest;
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
@RequestMapping("/api/v1/projects/{sharedProjectId}/toolchains")
public class ProjectToolchainController {

    private final ProjectToolchainService projectToolchainService;
    private final CurrentUserProvider currentUserProvider;

    public ProjectToolchainController(ProjectToolchainService projectToolchainService,
                                      CurrentUserProvider currentUserProvider) {
        this.projectToolchainService = projectToolchainService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public ProjectToolchainsResponse getProjectToolchains(@PathVariable Long sharedProjectId) {
        return projectToolchainService.getProjectToolchains(currentUserProvider.getCurrentUserAccountId(), sharedProjectId);
    }

    /** PUT body: {"toolchains": [{"tool": "node", "version": "22"}], "tauriImageEnabled": false} */
    @PutMapping
    public ProjectToolchainsResponse updateProjectToolchains(
            @PathVariable Long sharedProjectId,
            @Valid @RequestBody UpdateProjectToolchainsRequest updateProjectToolchainsRequest) {
        return projectToolchainService.updateProjectToolchains(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId, updateProjectToolchainsRequest);
    }
}
