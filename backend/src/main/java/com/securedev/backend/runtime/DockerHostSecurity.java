package com.securedev.backend.runtime;

/**
 * J1: what the Docker daemon reports about its own confinement ({@code docker info} security options).
 *
 * @param rootless the daemon runs rootless (user namespace: container root = the daemon's user)
 * @param seccomp  seccomp is available (Docker then applies its default profile to every container)
 * @param appArmor AppArmor is available
 */
public record DockerHostSecurity(boolean rootless, boolean seccomp, boolean appArmor, String operatingSystem,
                                 String kernelVersion) {
}
