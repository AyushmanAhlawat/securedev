package com.securedev.backend.deploy;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * J1/J2: how SecureDev is deployed, from {@code securedev.deployment.*}. {@code environment} comes from SECUREDEV_ENV:
 * "development" (default; local work, no production checks) or "production" (the start-up checks must pass, or
 * SecureDev refuses to start). Anything else is refused at start, so a typo never silently means development.
 *
 * @param environment          "development" or "production"
 * @param dockerDaemonConfig   daemon.json to read the address pools from; empty = the rootless default
 *                             (~/.config/docker/daemon.json), then /etc/docker/daemon.json
 * @param minWorkspaceNetworks networks the address pools must hold (one per workspace + the infrastructure ones)
 * @param requireAppArmor      production refuses to start without AppArmor confinement (false only for SELinux hosts)
 * @param subuidFile           where the rootless user's subordinate uids are listed
 */
@ConfigurationProperties(prefix = "securedev.deployment")
public record DeploymentProperties(
        @DefaultValue("development") String environment,
        @DefaultValue("") String dockerDaemonConfig,
        @DefaultValue("64") int minWorkspaceNetworks,
        @DefaultValue("true") boolean requireAppArmor,
        @DefaultValue("/etc/subuid") String subuidFile
) {

    public static final String DEVELOPMENT = "development";
    public static final String PRODUCTION = "production";

    public DeploymentProperties {
        if (!DEVELOPMENT.equals(environment) && !PRODUCTION.equals(environment)) {
            throw new IllegalArgumentException("SECUREDEV_ENV must be \"development\" or \"production\"");
        }
    }

    public boolean production() {
        return PRODUCTION.equals(environment);
    }
}
