package com.securedev.backend.runtime;

/** Labels on every container and network SecureDev creates. Anything without MANAGED_BY is never touched. */
public final class WorkspaceContainerLabels {

    public static final String MANAGED_BY = "managed-by";
    public static final String MANAGED_BY_VALUE = "securedev";
    public static final String WORKSPACE_ID = "securedev.workspace-id";
    public static final String KIND = "securedev.kind";
    public static final String KIND_WORKSPACE = "workspace";
    /** Short-lived mise runs; never touched by the workspace idle reaper. */
    public static final String KIND_TOOLCHAIN_INSTALLER = "toolchain-installer";
    /** Long-running SecureDev services (package gateway, npm cache); never reaped, never a workspace. */
    public static final String KIND_INFRASTRUCTURE = "infrastructure";
    /** J1: a short-lived production start-up probe (ownership, confinement, kernel). */
    public static final String KIND_STARTUP_PROBE = "startup-probe";
    /** On infrastructure containers and networks, e.g. "package-gateway", "egress", "workspace". */
    public static final String ROLE = "securedev.role";
    /** A project service (mongo, redis, …) of one workspace; shares that workspace container's network. */
    public static final String KIND_WORKSPACE_SERVICE = "workspace-service";
    public static final String SERVICE_ALIAS = "securedev.service-alias";
    public static final String SERVICE_FINGERPRINT = "securedev.service-fingerprint";
    public static final String SERVICE_NETWORK_CONTAINER = "securedev.service-network-container";
    /** Feature O1: the company (tenant) a workspace container, workspace network or service container belongs to. */
    public static final String COMPANY = "securedev.company";

    /** The SecureDev installation that created the object (see RuntimeInstanceProperties). */
    public static final String INSTANCE = "securedev.instance";

    private WorkspaceContainerLabels() {
    }
}
