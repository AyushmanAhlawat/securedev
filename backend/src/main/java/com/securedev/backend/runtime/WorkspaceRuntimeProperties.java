package com.securedev.backend.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * Workspace container settings, from {@code securedev.runtime.*} in application.properties.
 *
 * @param dockerHost                    local Docker socket, e.g. "unix:///var/run/docker.sock"
 * @param baseImage                     L0 image for every workspace container
 * @param tauriImage                    L0b image (base + Tauri Linux libraries)
 * @param cpuLimit                      CPUs per container (1.0 = one core)
 * @param memoryBytes                   memory per container; swap is disabled (memory + swap = this value)
 * @param pidsLimit                     max processes per container
 * @param idleTimeout                   a container with no terminal session for this long is stopped
 * @param maxTerminalsPerWorkspace      open terminal sessions allowed per workspace
 * @param workspaceRootDirectory        only folders inside this may be mounted at /workspace
 * @param workspaceCacheRootDirectory   private per-workspace caches ("&lt;workspaceId&gt;"), mounted at /home/dev/.cache
 * @param toolchainStoreRootDirectory   only folders inside this may be mounted (read-only) as the toolchain store
 * @param forbiddenMountDirectories     never mounted and never inside a mount (git stores, mirrors)
 */
@ConfigurationProperties(prefix = "securedev.runtime")
public record WorkspaceRuntimeProperties(
        @DefaultValue("unix:///var/run/docker.sock") String dockerHost,
        @DefaultValue("securedev-base:1") String baseImage,
        @DefaultValue("securedev-base-tauri:1") String tauriImage,
        @DefaultValue("1.0") double cpuLimit,
        @DefaultValue("2147483648") long memoryBytes,
        @DefaultValue("256") long pidsLimit,
        @DefaultValue("30m") Duration idleTimeout,
        @DefaultValue("3") int maxTerminalsPerWorkspace,
        @DefaultValue("workspaces") String workspaceRootDirectory,
        @DefaultValue("workspace-caches") String workspaceCacheRootDirectory,
        @DefaultValue("toolchain-store") String toolchainStoreRootDirectory,
        @DefaultValue({}) List<String> forbiddenMountDirectories
) {
}
