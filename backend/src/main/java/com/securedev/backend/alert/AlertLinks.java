package com.securedev.backend.alert;

/** Pages of the app an alert can open (never a file path). */
final class AlertLinks {

    static final String HOME = "/home";
    static final String MEMBERS = "/settings/members";
    static final String SECURITY = "/settings/members";
    static final String GITHUB = "/home";

    private AlertLinks() {
    }

    static String project(Long sharedProjectId) {
        return sharedProjectId == null ? HOME : "/workspace/" + sharedProjectId;
    }
}
