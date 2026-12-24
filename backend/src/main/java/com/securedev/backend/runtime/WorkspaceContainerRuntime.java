package com.securedev.backend.runtime;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Talks to Docker. Every method that takes a container id first checks the container carries
 * managed-by=securedev, so containers SecureDev did not create are never touched.
 *
 * @see WorkspaceContainerSpecFactory the only source of specs
 */
public interface WorkspaceContainerRuntime {

    /** @return the new container's id */
    String createContainer(WorkspaceContainerSpec workspaceContainerSpec);

    void startContainer(String containerId);

    /** No-op if it is already stopped or gone. */
    void stopContainer(String containerId);

    /** Force-removes it. No-op if it is already gone. */
    void removeContainer(String containerId);

    /** Empty if the container is gone or is not managed by SecureDev. */
    Optional<WorkspaceContainerSummary> findContainer(String containerId);

    /** This company's containers labelled with this workspace id (normally zero or one), plus unlabelled ones from
     *  before Feature O so they get replaced. */
    List<WorkspaceContainerSummary> findWorkspaceContainers(Long companyId, String workspaceId);

    /** Every container labelled managed-by=securedev, running or not. */
    List<WorkspaceContainerSummary> findManagedContainers();

    /** Interactive "bash -l" as uid 1000 in /workspace, with a TTY of this size. */
    WorkspaceShellSession openInteractiveShell(String containerId, int columns, int rows,
                                               WorkspaceShellOutputListener workspaceShellOutputListener);

    /**
     * Creates, starts and waits for a short-lived container, then always removes it.
     *
     * @throws WorkspaceContainerRuntimeException on a Docker failure or when it runs longer than the timeout
     */
    OneShotContainerResult runOneShotContainer(WorkspaceContainerSpec workspaceContainerSpec, java.time.Duration timeout);

    /** Docker's CPU architecture, e.g. "aarch64" or "x86_64". */
    String dockerArchitecture();

    /** J1: the daemon's confinement (rootless, seccomp, AppArmor) for the production start-up checks. */
    default DockerHostSecurity dockerHostSecurity() {
        throw new WorkspaceContainerRuntimeException("Docker info is not available");
    }

    // ---------- Feature I2: networks and long-running service containers ----------

    /**
     * Creates a bridge network labelled managed-by=securedev (plus these labels), or returns the existing one.
     *
     * @param internal true = no route to the internet or the host
     * @return the network id
     * @throws WorkspaceContainerRuntimeException if a network with this name exists but is not SecureDev's
     */
    String createNetwork(String networkName, boolean internal, Map<String, String> labels);

    /** Connects a managed container to a managed network with these DNS aliases; no-op if already connected. */
    void connectContainerToNetwork(String containerId, String networkName, List<String> aliases);

    /** No-op if the container is gone or not connected. */
    void disconnectContainerFromNetwork(String containerId, String networkName);

    /** Disconnects every container from it, then removes it. Only managed networks; no-op if it is gone. */
    void removeNetwork(String networkName);

    /** Every network labelled managed-by=securedev. */
    List<ManagedNetworkSummary> findManagedNetworks();

    /** Creates (on spec.networkName, with its aliases) and starts the container; returns its id. */
    String startInfrastructureContainer(InfrastructureContainerSpec infrastructureContainerSpec);

    /** Managed infrastructure containers with this securedev.role label, running or not. */
    List<WorkspaceContainerSummary> findInfrastructureContainers(String role);

    ContainerHealth containerHealth(String containerId);

    /**
     * Asks a managed service container to reopen its log files (SIGUSR1; nginx then writes a fresh access log).
     * No other signal can be sent. No-op if the container is gone or not running.
     */
    void reopenServiceLogs(String containerId);

    /**
     * The local image's content id ("sha256:…" from docker inspect), or empty if the image is not present. Part of
     * the workspace container fingerprint: a rebuilt image (same name, new content) recreates containers.
     */
    Optional<String> imageIdOf(String imageName);

    // ---------- Feature I3: project services ----------

    /**
     * Makes sure "name@sha256:…" is present, pulling it SERVER-side if needed (only ever by digest).
     *
     * @throws WorkspaceContainerRuntimeException if the pull fails
     */
    void ensureImagePresent(String imageReferenceByDigest);

    /** Creates and starts the service in its workspace container's network namespace; returns its id. */
    String startServiceContainer(ServiceContainerSpec serviceContainerSpec);

    /** This installation's service containers of one workspace in this company (plus unlabelled ones from before
     *  Feature O), running or not. */
    List<WorkspaceServiceContainerSummary> findWorkspaceServiceContainers(Long companyId, String workspaceId);

    /**
     * Runs one command in a RUNNING managed container as this user, in this folder, and waits. The time limit is
     * enforced inside the container (coreutils timeout, then KILL), so a hung command really ends.
     *
     * @param command         argv, e.g. ["bash", "-lc", "npm install"] (never through a host shell)
     * @param maxOutputBytes  stdout + stderr kept (the rest is dropped and outputTruncated is set)
     * @throws WorkspaceContainerRuntimeException the container is gone or stopped, or Docker failed
     * @throws WorkspaceContainerPausedException  the container is paused (it was not started)
     */
    ContainerCommandResult runCommandInContainer(String containerId, String containerUser, String workingDirectory,
                                                 List<String> command, java.time.Duration timeout, int maxOutputBytes);

    /**
     * Feature T: the same, and each piece of kept output is also handed to {@code outputListener} as it arrives (raw
     * bytes, possibly ending mid-character), so a caller can show a live log.
     */
    default ContainerCommandResult runCommandInContainer(String containerId, String containerUser, String workingDirectory,
                                                         List<String> command, java.time.Duration timeout,
                                                         int maxOutputBytes,
                                                         java.util.function.Consumer<byte[]> outputListener) {
        ContainerCommandResult result = runCommandInContainer(containerId, containerUser, workingDirectory, command,
                timeout, maxOutputBytes);
        outputListener.accept(result.output().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return result;
    }

    /**
     * Feature C2: runs the workspace image's file helper in a RUNNING managed container as the workspace user (argv
     * only, never a shell), with these bytes on stdin. The time limit is enforced inside the container.
     *
     * @throws WorkspaceContainerRuntimeException the container is gone, stopped or paused, or Docker failed
     */
    ContainerFileHelperResult runFileHelper(String containerId, List<String> helperArguments, byte[] standardInput,
                                            java.time.Duration timeout, int maxOutputBytes);

    /**
     * Feature C2: does this managed container run the CURRENT content of its image (same image ID as the local image
     * of that name)? True when that image is not present locally (nothing newer to move to).
     *
     * @throws WorkspaceContainerRuntimeException the container is gone or not managed, or Docker failed
     */
    boolean runsCurrentImage(String containerId);

    /** Feature C2: freezes every process of a managed container (docker pause). */
    void pauseContainer(String containerId);

    /** Feature C2: lets a paused container continue; no-op if it is not paused or is gone. */
    void unpauseContainer(String containerId);

    /** Feature C2: this installation's managed containers that are paused (startup recovery). */
    List<String> findPausedManagedContainerIds();

    /** Feature C2: one label of a local image (e.g. securedev.files-helper), empty if the image or label is missing. */
    Optional<String> imageLabelOf(String imageName, String labelName);

    /** Feature I4: the IPv4 address of a managed container on a managed network (empty if it is not attached). */
    Optional<String> containerAddressOn(String containerId, String networkName);

    /** Feature I4: the 127.0.0.1 host port Docker chose for a managed container's published TCP port. */
    Optional<Integer> loopbackPublishedPortOf(String containerId, int containerPort);

    /** Feature I4: asks a managed infrastructure container to reload its configuration (SIGHUP only). */
    void reloadInfrastructureContainer(String containerId);

    /**
     * J5.2: removes untagged ("dangling") images carrying this label filter ("key" or "key=value"), e.g. the previous
     * build of a rebuilt SecureDev image; an image still used by a container stays. Returns how many went.
     */
    default int removeDanglingImages(String labelFilter) {
        throw new UnsupportedOperationException("Not supported by this runtime");
    }
}
