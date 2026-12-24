package com.securedev.backend.alert;

/** Pages of the app an alert can open (never a file path). */
final class AlertLinks {

    static final String HOME = "/home";
    static final String MEMBERS = "/settings/members";
    static final String SECURITY = "/settings/members";
    static final String GITHUB = "/settings/github";
    static final String PROFILE = "/settings/profile";

    private AlertLinks() {
    }

    static final String ANTI_LEAK_SECTION = "anti-leak";
    static final String TESTS_SECTION = "tests";

    /** One section (tab) of the project page. */
    static String projectSection(Long sharedProjectId, String section) {
        return project(sharedProjectId) + "?section=" + section;
    }

    /** The project page. */
    static String project(Long sharedProjectId) {
        return sharedProjectId == null ? HOME : "/projects/" + sharedProjectId;
    }

    /** The member's workspace of a project (where a setup log or an update is acted on). */
    static String workspace(Long sharedProjectId) {
        return sharedProjectId == null ? HOME : "/workspace/" + sharedProjectId;
    }
}
