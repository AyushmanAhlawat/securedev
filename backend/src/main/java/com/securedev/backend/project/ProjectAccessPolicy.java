package com.securedev.backend.project;

/**
 * The ONE place that decides who may access what in a project.
 * Other modules call this; they never query ProjectMember themselves.
 */
public interface ProjectAccessPolicy {

    /**
     * For anything that uses the GitHub repo (workspaces, files, branches, pushes).
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 if no access (hides the project),
     *         409 if the project is not ACTIVE (GitHub App access suspended or removed)
     */
    ProjectAccessGrant requireProjectAccess(Long userAccountId, Long sharedProjectId);

    /**
     * Membership only, whatever the project status: for screens that must stay readable while the
     * project is disabled (e.g. the owner's audit log explaining why).
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 if no access (hides the project)
     */
    ProjectAccessGrant requireProjectMembership(Long userAccountId, Long sharedProjectId);

    /**
     * @throws org.springframework.web.server.ResponseStatusException
     *         404 if no access, 403 if the path is outside the user's shared folder
     */
    /**
     * Every project the user is a member (or owner) of, whatever its status, with their scope. For per-user
     * views such as the notification feed; never throws.
     */
    java.util.List<ProjectAccessGrant> listProjectAccessGrantsOfUser(Long userAccountId);

    ProjectAccessGrant requirePathAccess(Long userAccountId, Long sharedProjectId, String normalizedRelativePath);
}