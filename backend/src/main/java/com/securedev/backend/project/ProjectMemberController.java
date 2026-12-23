package com.securedev.backend.project;

import com.securedev.backend.project.dto.ChangeProjectMemberFolderRequest;
import com.securedev.backend.project.dto.InviteProjectMemberRequest;
import com.securedev.backend.project.dto.ProjectMemberResponse;
import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/projects/{sharedProjectId}/members")
public class ProjectMemberController {

    private final ProjectMemberService projectMemberService;
    private final CurrentUserProvider currentUserProvider;

    public ProjectMemberController(ProjectMemberService projectMemberService,
                                   CurrentUserProvider currentUserProvider) {
        this.projectMemberService = projectMemberService;
        this.currentUserProvider = currentUserProvider;
    }

    /** POST → invite a user to the whole project or one folder (OWNER only). */
    @PostMapping
    public ResponseEntity<ProjectMemberResponse> inviteProjectMember(
            @PathVariable Long sharedProjectId,
            @RequestBody InviteProjectMemberRequest inviteProjectMemberRequest) {
        ProjectMemberResponse invitedProjectMember = projectMemberService.inviteProjectMember(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId, inviteProjectMemberRequest);
        return ResponseEntity.status(HttpStatus.CREATED).body(invitedProjectMember);
    }

    /** GET → list members (OWNER only). */
    @GetMapping
    public ResponseEntity<List<ProjectMemberResponse>> listProjectMembers(@PathVariable Long sharedProjectId) {
        return ResponseEntity.ok(projectMemberService.listProjectMembers(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId));
    }

    /** DELETE /{projectMemberId} → remove access (OWNER only, owner row can't be removed). */
    @PutMapping("/{projectMemberId}")
    public ResponseEntity<ProjectMemberResponse> changeProjectMemberFolder(@PathVariable Long sharedProjectId,
                                                                           @PathVariable Long projectMemberId,
                                                                           @RequestBody ChangeProjectMemberFolderRequest request) {
        return ResponseEntity.ok(projectMemberService.changeProjectMemberFolder(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId, projectMemberId,
                request == null ? null : request.sharedFolderPath()));
    }

    @DeleteMapping("/{projectMemberId}")
    public ResponseEntity<Void> removeProjectMember(@PathVariable Long sharedProjectId,
                                                    @PathVariable Long projectMemberId) {
        projectMemberService.removeProjectMember(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId, projectMemberId);
        return ResponseEntity.noContent().build();
    }
}