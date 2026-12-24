package com.securedev.backend.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * J1: confinement added to EVERY container SecureDev creates (workspace, installer, project services, gateways), from
 * {@code securedev.runtime.security.*}. Docker's default seccomp profile always applies (it is reviewed in
 * docs/deploy-checklist.md); these only name stricter or explicit ones.
 *
 * @param appArmorProfile    AppArmor profile name, e.g. "docker-default" or a loaded "securedev-workspace"; empty = Docker's
 *                           default for the host (production checks that a profile is active)
 * @param seccompProfilePath a seccomp JSON file stricter than Docker's default; empty = Docker's default
 */
@ConfigurationProperties(prefix = "securedev.runtime.security")
public record ContainerSecurityProperties(
        @DefaultValue("") String appArmorProfile,
        @DefaultValue("") String seccompProfilePath
) {

    public static ContainerSecurityProperties none() {
        return new ContainerSecurityProperties("", "");
    }
}
