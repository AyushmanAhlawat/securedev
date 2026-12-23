package com.securedev.backend.onboarding;

/** Feature O4 onboarding, in order. CONNECT_GITHUB and CHOOSE_REPOSITORIES block the company's project data. */
public enum OnboardingStep {
    CONNECT_GITHUB,
    CHOOSE_REPOSITORIES,
    INVITE_TEAM,
    DONE;

    public boolean blocksProjectData() {
        return this == CONNECT_GITHUB || this == CHOOSE_REPOSITORIES;
    }
}
