package com.securedev.backend.projectservices;

import com.securedev.backend.projectservices.dto.ComposeImportResponse;
import com.securedev.backend.projectservices.dto.ProjectServicesResponse;
import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** A project's services, dev env values and setup commands: everyone in the project reads, the owner confirms. */
@RestController
@RequestMapping("/api/v1/projects/{sharedProjectId}/services")
public class ProjectServicesController {

    private final ProjectServicesService projectServicesService;
    private final CurrentUserProvider currentUserProvider;

    public ProjectServicesController(ProjectServicesService projectServicesService,
                                     CurrentUserProvider currentUserProvider) {
        this.projectServicesService = projectServicesService;
        this.currentUserProvider = currentUserProvider;
    }

    /** Never cached: the owner's view holds dev env values. */
    @GetMapping
    public ResponseEntity<ProjectServicesResponse> getProjectServices(@PathVariable Long sharedProjectId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(projectServicesService
                .getProjectServices(currentUserProvider.getCurrentUserAccountId(), sharedProjectId));
    }

    /** PUT {"services":[…],"env":{…},"setup":[…],"run":{…}} → confirmed (owner only); same rules as services.yaml. */
    @PutMapping
    public ResponseEntity<ProjectServicesResponse> confirmProjectServices(@PathVariable Long sharedProjectId,
                                                                          @RequestBody Map<String, Object> rawDefinition) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(projectServicesService
                .confirmProjectServices(currentUserProvider.getCurrentUserAccountId(), sharedProjectId, rawDefinition));
    }

    /** Reads the compose file of the default branch: a proposal to review (nothing is stored or confirmed). */
    @PostMapping("/import-compose")
    public ResponseEntity<ComposeImportResponse> importComposeFile(@PathVariable Long sharedProjectId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(projectServicesService
                .importComposeFile(currentUserProvider.getCurrentUserAccountId(), sharedProjectId));
    }
}
