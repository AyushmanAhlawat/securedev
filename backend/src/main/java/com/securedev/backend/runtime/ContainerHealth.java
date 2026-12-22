package com.securedev.backend.runtime;

/** A managed container's state as Docker's HEALTHCHECK reports it. */
public enum ContainerHealth {
    /** Gone, or not managed by SecureDev. */
    MISSING,
    NOT_RUNNING,
    STARTING,
    HEALTHY,
    UNHEALTHY,
    /** Running, but the image has no HEALTHCHECK. */
    NO_HEALTHCHECK
}
