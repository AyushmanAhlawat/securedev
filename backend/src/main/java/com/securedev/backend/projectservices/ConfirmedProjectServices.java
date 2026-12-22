package com.securedev.backend.projectservices;

/** The owner-confirmed definition of a project, for running workspaces (internal; holds dev env values). */
public record ConfirmedProjectServices(Long sharedProjectId, int version, ProjectServicesDefinition definition) {

    @Override
    public String toString() {
        return "ConfirmedProjectServices[" + sharedProjectId + ", v" + version + ", " + definition.describeCounts() + "]";
    }
}
