package com.securedev.backend.access;

import java.util.Arrays;
import java.util.Optional;

/**
 * Feature O3: the fixed list of permissions. Roles are sets of these. COMPANY permissions apply company-wide; PROJECT
 * permissions apply in the projects a person is a member of (in every project with PROJECTS_MANAGE).
 */
public enum Permission {
    COMPANY_SETTINGS_MANAGE("company.settings.manage", Scope.COMPANY, "Change the company's details"),
    MEMBERS_INVITE("members.invite", Scope.COMPANY, "Invite people to the company"),
    MEMBERS_MANAGE("members.manage", Scope.COMPANY, "Change members' roles and remove members"),
    ROLES_MANAGE("roles.manage", Scope.COMPANY, "Create, change and delete custom roles"),
    GITHUB_MANAGE("github.manage", Scope.COMPANY, "Connect GitHub for the company"),
    PROJECTS_CREATE("projects.create", Scope.COMPANY, "Turn repositories into projects"),
    PROJECTS_MANAGE("projects.manage", Scope.COMPANY, "Manage every project, also ones they are not a member of"),
    AUDIT_VIEW("audit.view", Scope.PROJECT, "See audit events and package requests"),
    PROJECT_MEMBERS_MANAGE("project.members.manage", Scope.PROJECT, "Give and take away project access"),
    PROJECT_SETTINGS_MANAGE("project.settings.manage", Scope.PROJECT,
            "Change build files, toolchains and copy limits"),
    PROJECT_SERVICES_CONFIRM("project.services.confirm", Scope.PROJECT, "Confirm a project's services"),
    PROJECT_PREVIEW_MANAGE("project.preview.manage", Scope.PROJECT, "Switch app previews on or off"),
    PROJECT_CODE_WRITE("project.code.write", Scope.PROJECT,
            "Change code: save files, terminal, commit, push, pull requests, previews, setup"),
    PROJECT_TESTS_BYPASS("project.tests.bypass", Scope.PROJECT,
            "Push or open a pull request without passing tests (with a reason; owners are told)"),
    MESSAGES_IMPORTANT("messages.important", Scope.COMPANY,
            "Send IMPORTANT messages (to their projects, or company-wide with messages.broadcast)"),
    MESSAGES_BROADCAST("messages.broadcast", Scope.COMPANY, "Send messages to the whole company");

    public enum Scope { COMPANY, PROJECT }

    private final String key;
    private final Scope scope;
    private final String description;

    Permission(String key, Scope scope, String description) {
        this.key = key;
        this.scope = scope;
        this.description = description;
    }

    public String key() { return key; }
    public Scope scope() { return scope; }
    public String description() { return description; }

    public static Optional<Permission> fromKey(String key) {
        return Arrays.stream(values()).filter(permission -> permission.key.equals(key)).findFirst();
    }
}
