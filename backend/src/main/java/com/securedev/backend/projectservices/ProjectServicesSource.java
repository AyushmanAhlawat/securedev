package com.securedev.backend.projectservices;

/** Where a definition came from. */
public enum ProjectServicesSource {
    /** .securedev/services.yaml on the default branch */
    REPOSITORY,
    /** the owner's PUT (possibly a compose import they reviewed) */
    OWNER
}
