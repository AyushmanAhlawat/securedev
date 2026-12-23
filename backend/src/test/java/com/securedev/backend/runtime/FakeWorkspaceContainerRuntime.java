package com.securedev.backend.runtime;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** In-memory Docker for tests: no daemon needed. Records the specs it was given. */
public class FakeWorkspaceContainerRuntime implements WorkspaceContainerRuntime {

    private final Map<String, WorkspaceContainerSummary> containersById = new ConcurrentHashMap<>();
    private final List<WorkspaceContainerSpec> createdSpecs = java.util.Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger nextContainerNumber = new AtomicInteger();
    private volatile boolean failNextStart;
    private final List<WorkspaceContainerSpec> oneShotSpecs = java.util.Collections.synchronizedList(new ArrayList<>());
    private final Map<String, String> latestVersionsByToolArgument = new ConcurrentHashMap<>();
    private volatile int installExitCode;
    private volatile boolean installWithOutsideLink;

    @Override
    public String createContainer(WorkspaceContainerSpec workspaceContainerSpec) {
        sleepBriefly();
        // Hex like Docker's ids (service containers check the id of the container whose network they share).
        String containerId = String.format("%064x", 0xfa000000L + nextContainerNumber.incrementAndGet());
        createdSpecs.add(workspaceContainerSpec);
        containersById.put(containerId, new WorkspaceContainerSummary(containerId,
                workspaceContainerSpec.labels().get(WorkspaceContainerLabels.WORKSPACE_ID),
                companyIdOf(workspaceContainerSpec.labels()), false, Instant.now()));
        return containerId;
    }

    @Override
    public void startContainer(String containerId) {
        if (failNextStart) {
            failNextStart = false;
            throw new WorkspaceContainerRuntimeException("Docker call failed: start container");
        }
        containersById.computeIfPresent(containerId, (id, summary) -> withRunning(summary, true));
        exitCodesById.remove(containerId);
    }

    @Override
    public void stopContainer(String containerId) {
        containersById.computeIfPresent(containerId, (id, summary) -> withRunning(summary, false));
    }

    @Override
    public void removeContainer(String containerId) {
        containersById.remove(containerId);
    }

    @Override
    public Optional<WorkspaceContainerSummary> findContainer(String containerId) {
        return containerId == null ? Optional.empty() : Optional.ofNullable(containersById.get(containerId));
    }

    @Override
    public List<WorkspaceContainerSummary> findWorkspaceContainers(Long companyId, String workspaceId) {
        return containersById.values().stream()
                .filter(summary -> workspaceId.equals(summary.workspaceId())
                        && (summary.companyId() == null || summary.companyId().equals(companyId)))
                .toList();
    }

    @Override
    public List<WorkspaceContainerSummary> findManagedContainers() {
        return List.copyOf(containersById.values());
    }

    @Override
    public WorkspaceShellSession openInteractiveShell(String containerId, int columns, int rows,
                                                      WorkspaceShellOutputListener workspaceShellOutputListener) {
        return new FakeEchoShellSession(workspaceShellOutputListener);
    }

    /**
     * "mise latest tool@x" prints the configured version; "mise install tool@v" writes a tiny fake install into
     * the /store mount (bin/&lt;tool&gt;), or exits with the configured code.
     */
    @Override
    public OneShotContainerResult runOneShotContainer(WorkspaceContainerSpec workspaceContainerSpec,
                                                      java.time.Duration timeout) {
        oneShotSpecs.add(workspaceContainerSpec);
        sleepBriefly();
        List<String> command = workspaceContainerSpec.command();
        String toolArgument = command.get(2);
        if ("latest".equals(command.get(1))) {
            String latestVersion = latestVersionsByToolArgument.get(toolArgument);
            return latestVersion == null ? new OneShotContainerResult(1, "") : new OneShotContainerResult(0, latestVersion + "\n");
        }
        if (installExitCode != 0) {
            return new OneShotContainerResult(installExitCode, "");
        }
        writeFakeInstall(workspaceContainerSpec, toolArgument);
        return new OneShotContainerResult(0, "");
    }

    private void writeFakeInstall(WorkspaceContainerSpec workspaceContainerSpec, String toolArgument) {
        java.nio.file.Path storeHostPath = workspaceContainerSpec.mounts().stream()
                .filter(mount -> mount.containerPath().equals("/store"))
                .findFirst().orElseThrow().hostPath();
        String toolName = toolArgument.substring(0, toolArgument.indexOf('@'));
        String version = toolArgument.substring(toolArgument.indexOf('@') + 1);
        java.nio.file.Path versionDirectory = storeHostPath.resolve("installs").resolve(toolName).resolve(version);
        try {
            if ("rust".equals(toolName)) {
                writeFakeRustInstall(storeHostPath, versionDirectory, version);
                return;
            }
            java.nio.file.Files.createDirectories(versionDirectory.resolve("bin"));
            java.nio.file.Files.writeString(versionDirectory.resolve("bin").resolve(toolName), "#!/bin/sh\necho " + version + "\n");
            if (installWithOutsideLink) {
                java.nio.file.Files.createSymbolicLink(versionDirectory.resolve("escape"), java.nio.file.Paths.get("/etc"));
            }
        } catch (java.io.IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    /** Like mise + rustup: installs/rust/&lt;v&gt; is an absolute link to the proxies; the real toolchain is in rustup/. */
    private static void writeFakeRustInstall(java.nio.file.Path storeHostPath, java.nio.file.Path miseVersionLink,
                                             String version) throws java.io.IOException {
        java.nio.file.Path toolchainDirectory = storeHostPath.resolve("rustup/toolchains")
                .resolve(version + "-aarch64-unknown-linux-gnu");
        java.nio.file.Files.createDirectories(toolchainDirectory.resolve("bin"));
        java.nio.file.Files.writeString(toolchainDirectory.resolve("bin/cargo"), "#!/bin/sh\necho cargo " + version + "\n");
        java.nio.file.Files.createDirectories(toolchainDirectory.resolve("share/doc/rust/html"));
        java.nio.file.Files.writeString(toolchainDirectory.resolve("share/doc/rust/html/index.html"), "<html></html>");
        java.nio.file.Files.createDirectories(miseVersionLink.getParent());
        java.nio.file.Files.createSymbolicLink(miseVersionLink, java.nio.file.Paths.get("/store/cargo/bin"));
    }

    public void setLatestVersion(String toolArgument, String latestVersion) {
        latestVersionsByToolArgument.put(toolArgument, latestVersion);
    }

    public void setInstallExitCode(int installExitCode) {
        this.installExitCode = installExitCode;
    }

    public void setInstallWithOutsideLink(boolean installWithOutsideLink) {
        this.installWithOutsideLink = installWithOutsideLink;
    }

    public List<WorkspaceContainerSpec> oneShotSpecs() {
        return List.copyOf(oneShotSpecs);
    }

    @Override
    public String dockerArchitecture() {
        return "aarch64";
    }

    /** Adds a container as if someone (or a crashed earlier run) had created it. */
    public void addExistingContainer(String containerId, String workspaceId, boolean running) {
        addExistingContainer(containerId, workspaceId, null, running);
    }

    /** @param companyId the securedev.company label (null: a container from before Feature O) */
    public void addExistingContainer(String containerId, String workspaceId, Long companyId, boolean running) {
        containersById.put(containerId, new WorkspaceContainerSummary(containerId, workspaceId, companyId, running,
                Instant.now()));
    }

    public void failNextStart() {
        this.failNextStart = true;
    }

    public List<WorkspaceContainerSpec> createdSpecs() {
        return List.copyOf(createdSpecs);
    }

    public Map<String, WorkspaceContainerSummary> containersById() {
        return Map.copyOf(containersById);
    }

    private static WorkspaceContainerSummary withRunning(WorkspaceContainerSummary summary, boolean running) {
        return new WorkspaceContainerSummary(summary.containerId(), summary.workspaceId(), summary.companyId(),
                running, summary.createdAt());
    }

    private static Long companyIdOf(Map<String, String> labels) {
        String companyLabel = labels.get(WorkspaceContainerLabels.COMPANY);
        return companyLabel == null ? null : Long.valueOf(companyLabel);
    }

    /** Widens the race window so the per-workspace lock is really exercised. */
    private static void sleepBriefly() {
        try {
            Thread.sleep(20);
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------- Feature I2: networks and service containers (in memory) ----------

    private final Map<String, ManagedNetworkSummary> networksByName = new ConcurrentHashMap<>();
    private final Map<String, java.util.Set<String>> connectedContainerIdsByNetwork = new ConcurrentHashMap<>();
    private final Map<String, java.util.Set<String>> aliasesByContainerAndNetwork = new ConcurrentHashMap<>();
    private final Map<String, InfrastructureContainerSpec> infrastructureSpecsById = new ConcurrentHashMap<>();
    private final Map<String, ContainerHealth> healthOverridesById = new ConcurrentHashMap<>();

    @Override
    public String createNetwork(String networkName, boolean internal, Map<String, String> labels) {
        return networksByName.computeIfAbsent(networkName, name -> new ManagedNetworkSummary(
                "fake-network-" + nextContainerNumber.incrementAndGet(), name,
                labels.get(WorkspaceContainerLabels.ROLE), labels.get(WorkspaceContainerLabels.WORKSPACE_ID),
                companyIdOf(labels), internal, List.of("172.30." + (networksByName.size() + 1) + ".0/24"))).networkId();
    }

    @Override
    public void connectContainerToNetwork(String containerId, String networkName, List<String> aliases) {
        if (!containersById.containsKey(containerId) || !networksByName.containsKey(networkName)) {
            throw new WorkspaceContainerRuntimeException("Network not found");
        }
        connectedContainerIdsByNetwork.computeIfAbsent(networkName, name -> ConcurrentHashMap.newKeySet()).add(containerId);
        aliasesByContainerAndNetwork.put(containerId + "@" + networkName, java.util.Set.copyOf(aliases));
    }

    @Override
    public void disconnectContainerFromNetwork(String containerId, String networkName) {
        java.util.Set<String> connected = connectedContainerIdsByNetwork.get(networkName);
        if (connected != null) {
            connected.remove(containerId);
        }
        aliasesByContainerAndNetwork.remove(containerId + "@" + networkName);
    }

    @Override
    public void removeNetwork(String networkName) {
        java.util.Set<String> connected = connectedContainerIdsByNetwork.remove(networkName);
        if (connected != null) {
            connected.forEach(containerId -> aliasesByContainerAndNetwork.remove(containerId + "@" + networkName));
        }
        networksByName.remove(networkName);
    }

    @Override
    public List<ManagedNetworkSummary> findManagedNetworks() {
        return List.copyOf(networksByName.values());
    }

    @Override
    public String startInfrastructureContainer(InfrastructureContainerSpec infrastructureContainerSpec) {
        if (!networksByName.containsKey(infrastructureContainerSpec.networkName())) {
            throw new WorkspaceContainerRuntimeException("Network not found");
        }
        String containerId = "fake-service-" + nextContainerNumber.incrementAndGet();
        containersById.put(containerId, new WorkspaceContainerSummary(containerId, null, null, true, Instant.now()));
        infrastructureSpecsById.put(containerId, infrastructureContainerSpec);
        connectContainerToNetwork(containerId, infrastructureContainerSpec.networkName(),
                infrastructureContainerSpec.networkAliases());
        return containerId;
    }

    @Override
    public List<WorkspaceContainerSummary> findInfrastructureContainers(String role) {
        return infrastructureSpecsById.entrySet().stream()
                .filter(entry -> role.equals(entry.getValue().role()) && containersById.containsKey(entry.getKey()))
                .map(entry -> containersById.get(entry.getKey()))
                .toList();
    }

    @Override
    public ContainerHealth containerHealth(String containerId) {
        WorkspaceContainerSummary summary = containerId == null ? null : containersById.get(containerId);
        if (summary == null) {
            return ContainerHealth.MISSING;
        }
        if (!summary.running()) {
            return ContainerHealth.NOT_RUNNING;
        }
        return healthOverridesById.getOrDefault(containerId, ContainerHealth.HEALTHY);
    }

    private final List<String> reopenedLogContainerIds = java.util.Collections.synchronizedList(new ArrayList<>());

    @Override
    public void reopenServiceLogs(String containerId) {
        reopenedLogContainerIds.add(containerId);
    }

    public List<String> reopenedLogContainerIds() {
        return List.copyOf(reopenedLogContainerIds);
    }

    public void setContainerHealth(String containerId, ContainerHealth containerHealth) {
        healthOverridesById.put(containerId, containerHealth);
    }

    public Map<String, InfrastructureContainerSpec> infrastructureSpecsById() {
        return Map.copyOf(infrastructureSpecsById);
    }

    public java.util.Set<String> connectedContainerIds(String networkName) {
        return java.util.Set.copyOf(connectedContainerIdsByNetwork.getOrDefault(networkName, java.util.Set.of()));
    }

    public java.util.Set<String> aliasesOf(String containerId, String networkName) {
        return aliasesByContainerAndNetwork.getOrDefault(containerId + "@" + networkName, java.util.Set.of());
    }

    private final Map<String, String> imageIdsByName = new ConcurrentHashMap<>();

    /** "sha256:fake-…" per image name until a test "rebuilds" it with {@link #setImageId}. */
    @Override
    public Optional<String> imageIdOf(String imageName) {
        return Optional.of(imageIdsByName.getOrDefault(imageName, "sha256:fake-" + imageName));
    }

    public void setImageId(String imageName, String imageId) {
        imageIdsByName.put(imageName, imageId);
    }

    // ---------- Feature I3: project services (in memory) ----------

    private final List<String> pulledImages = java.util.Collections.synchronizedList(new ArrayList<>());
    private final Map<String, ServiceContainerSpec> serviceSpecsById = new ConcurrentHashMap<>();

    private final java.util.Set<String> unpullableImages = ConcurrentHashMap.newKeySet();
    private final java.util.Set<String> unstartableServiceAliases = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> exitCodesById = new ConcurrentHashMap<>();

    /** Every pull of an image whose reference starts with this fails (like a registry outage). */
    public void failPullsOf(String imageReferencePrefix) {
        unpullableImages.add(imageReferencePrefix);
    }

    public void allowAllPulls() {
        unpullableImages.clear();
    }

    /** Creating a service container with this alias fails (like a Docker error). */
    public void failStartsOfService(String alias) {
        unstartableServiceAliases.add(alias);
    }

    /** A running service container crashes with this exit code. */
    public void crashServiceContainer(String containerId, int exitCode) {
        containersById.computeIfPresent(containerId, (id, summary) -> withRunning(summary, false));
        exitCodesById.put(containerId, exitCode);
    }

    @Override
    public void ensureImagePresent(String imageReferenceByDigest) {
        if (!imageReferenceByDigest.contains("@sha256:")) {
            throw new WorkspaceContainerRuntimeException("Service images are pulled by digest only");
        }
        if (unpullableImages.stream().anyMatch(imageReferenceByDigest::startsWith)) {
            throw new WorkspaceContainerRuntimeException("Docker call failed: pull image");
        }
        if (!pulledImages.contains(imageReferenceByDigest)) {
            pulledImages.add(imageReferenceByDigest);
        }
    }

    @Override
    public String startServiceContainer(ServiceContainerSpec serviceContainerSpec) {
        if (unstartableServiceAliases.contains(serviceContainerSpec.labels().get(WorkspaceContainerLabels.SERVICE_ALIAS))) {
            throw new WorkspaceContainerRuntimeException("Docker call failed: create service");
        }
        String containerId = String.format("%064x", 0xfb000000L + nextContainerNumber.incrementAndGet());
        containersById.put(containerId, new WorkspaceContainerSummary(containerId,
                serviceContainerSpec.labels().get(WorkspaceContainerLabels.WORKSPACE_ID),
                companyIdOf(serviceContainerSpec.labels()), true, Instant.now()));
        serviceSpecsById.put(containerId, serviceContainerSpec);
        return containerId;
    }

    @Override
    public List<WorkspaceServiceContainerSummary> findWorkspaceServiceContainers(Long companyId, String workspaceId) {
        return serviceSpecsById.entrySet().stream()
                .filter(entry -> containersById.containsKey(entry.getKey()))
                .filter(entry -> companyId.equals(companyIdOf(entry.getValue().labels())))
                .filter(entry -> workspaceId.equals(entry.getValue().labels().get(WorkspaceContainerLabels.WORKSPACE_ID)))
                .map(entry -> new WorkspaceServiceContainerSummary(entry.getKey(), workspaceId,
                        entry.getValue().labels().get(WorkspaceContainerLabels.SERVICE_ALIAS),
                        entry.getValue().labels().get(WorkspaceContainerLabels.SERVICE_NETWORK_CONTAINER),
                        entry.getValue().labels().get(WorkspaceContainerLabels.SERVICE_FINGERPRINT),
                        containersById.get(entry.getKey()).running(), exitCodesById.get(entry.getKey())))
                .toList();
    }

    public List<String> pulledImages() {
        return List.copyOf(pulledImages);
    }

    public Map<String, ServiceContainerSpec> serviceSpecsById() {
        return Map.copyOf(serviceSpecsById);
    }

    // ---------- Feature I3: commands in containers (setup) ----------

    /** What a command run gives back; by default "exit 0" with an echo of the command. */
    public interface CommandResponder {
        ContainerCommandResult respond(List<String> command, java.time.Duration timeout, int maxOutputBytes);
    }

    private volatile CommandResponder commandResponder = (command, timeout, maxOutputBytes) ->
            new ContainerCommandResult(0, "ran: " + command.get(command.size() - 1) + "\n", false, false);
    private final List<List<String>> ranCommands = java.util.Collections.synchronizedList(new ArrayList<>());

    public void respondToCommandsWith(CommandResponder newCommandResponder) {
        commandResponder = newCommandResponder;
    }

    public List<List<String>> ranCommands() {
        return List.copyOf(ranCommands);
    }

    // ---------- Feature C2: file helper and pause (in memory) ----------

    private final java.util.Set<String> pausedContainerIds = ConcurrentHashMap.newKeySet();
    private final List<String> pauseEvents = java.util.Collections.synchronizedList(new ArrayList<>());

    @Override
    public ContainerFileHelperResult runFileHelper(String containerId, List<String> helperArguments,
                                                   byte[] standardInput, java.time.Duration timeout, int maxOutputBytes) {
        throw new WorkspaceContainerRuntimeException("The fake runtime has no file helper");
    }

    private final java.util.Set<String> containersOnAnOlderImage = ConcurrentHashMap.newKeySet();

    @Override
    public boolean runsCurrentImage(String containerId) {
        if (!containersById.containsKey(containerId)) {
            throw new WorkspaceContainerRuntimeException("Container is gone");
        }
        return !containersOnAnOlderImage.contains(containerId);
    }

    public void runsAnOlderImage(String containerId) {
        containersOnAnOlderImage.add(containerId);
    }

    @Override
    public void pauseContainer(String containerId) {
        pausedContainerIds.add(containerId);
        pauseEvents.add("pause " + containerId);
    }

    @Override
    public void unpauseContainer(String containerId) {
        if (pausedContainerIds.remove(containerId)) {
            pauseEvents.add("unpause " + containerId);
        }
    }

    @Override
    public List<String> findPausedManagedContainerIds() {
        return List.copyOf(pausedContainerIds);
    }

    @Override
    public Optional<String> imageLabelOf(String imageName, String labelName) {
        return Optional.ofNullable(imageLabels.get(imageName + " " + labelName));
    }

    private final Map<String, String> imageLabels = new ConcurrentHashMap<>();

    public void setImageLabel(String imageName, String labelName, String value) {
        imageLabels.put(imageName + " " + labelName, value);
    }

    public List<String> pauseEvents() {
        return List.copyOf(pauseEvents);
    }

    public boolean isPaused(String containerId) {
        return pausedContainerIds.contains(containerId);
    }

    @Override
    public ContainerCommandResult runCommandInContainer(String containerId, String containerUser, String workingDirectory,
                                                        List<String> command, java.time.Duration timeout, int maxOutputBytes) {
        WorkspaceContainerSummary container = containersById.get(containerId);
        if (container == null || !container.running()) {
            throw new WorkspaceContainerRuntimeException("Container is not running");
        }
        if (pausedContainerIds.contains(containerId)) {
            throw new WorkspaceContainerPausedException(); // like Docker: no exec starts in a paused container
        }
        ranCommands.add(List.copyOf(command));
        return commandResponder.respond(command, timeout, maxOutputBytes);
    }

    // ---------- Feature I4 ----------

    private final java.util.List<String> reloadedContainerIds = java.util.Collections.synchronizedList(new ArrayList<>());

    /** A stable fake address per container and network, like Docker's (only while attached). */
    @Override
    public Optional<String> containerAddressOn(String containerId, String networkName) {
        java.util.Set<String> connected = connectedContainerIdsByNetwork.get(networkName);
        if (!containersById.containsKey(containerId) || connected == null || !connected.contains(containerId)) {
            return Optional.empty();
        }
        int hash = Math.floorMod((containerId + networkName).hashCode(), 250);
        return Optional.of("10.99." + Math.floorMod(networkName.hashCode(), 250) + "." + (hash + 2));
    }

    private volatile int publishedHostPort = -1;

    /** Published ports appear on this 127.0.0.1 port (a test runs a stand-in there). */
    public void publishLoopbackPortsAt(int hostPort) {
        publishedHostPort = hostPort;
    }

    @Override
    public Optional<Integer> loopbackPublishedPortOf(String containerId, int containerPort) {
        InfrastructureContainerSpec spec = infrastructureSpecsById.get(containerId);
        if (spec == null || !spec.loopbackPublishedPorts().contains(containerPort)) {
            return Optional.empty();
        }
        return Optional.of(publishedHostPort > 0 ? publishedHostPort : 40_000 + containerPort);
    }

    public Optional<InfrastructureContainerSpec> infrastructureSpecOf(String containerId) {
        return Optional.ofNullable(infrastructureSpecsById.get(containerId));
    }

    public boolean isConnected(String containerId, String networkName) {
        java.util.Set<String> connected = connectedContainerIdsByNetwork.get(networkName);
        return connected != null && connected.contains(containerId);
    }

    @Override
    public void reloadInfrastructureContainer(String containerId) {
        if (!infrastructureSpecsById.containsKey(containerId)) {
            throw new WorkspaceContainerRuntimeException("Workspace container not found");
        }
        reloadedContainerIds.add(containerId);
    }

    public List<String> reloadedContainerIds() {
        return List.copyOf(reloadedContainerIds);
    }
}
