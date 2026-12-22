package com.securedev.backend.project;

/** Published when a project stops being ACTIVE (GitHub App suspended/removed); listeners run after the commit. */
public record SharedProjectDisabledEvent(Long companyId, Long sharedProjectId) {
}
