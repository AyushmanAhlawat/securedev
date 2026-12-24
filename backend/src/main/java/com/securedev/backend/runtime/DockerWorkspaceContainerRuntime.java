package com.securedev.backend.runtime;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.exception.DockerClientException;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.StreamType;
import com.github.dockerjava.core.command.WaitContainerResultCallback;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.ExecCreateCmdResponse;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.exception.DockerException;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.exception.NotModifiedException;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.ContainerNetwork;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.github.dockerjava.api.model.Network;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Mount;
import com.github.dockerjava.api.model.MountType;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * docker-java over the local Docker socket. Docker's own error text can contain host paths, so only the
 * exception class is logged and callers get fixed messages.
 */
@Component
public class DockerWorkspaceContainerRuntime implements WorkspaceContainerRuntime {

    /** Feature C2: the file helper in the workspace image, always run as the workspace user. */
    public static final String FILE_HELPER_PATH = "/usr/local/libexec/securedev-files";
    private static final String FILE_HELPER_USER = "1000:1000";

    /** Feature I4: the only host address a port is ever published on. */
    private static final String LOOPBACK_ADDRESS = "127.0.0.1";

    private static final Logger LOGGER = LoggerFactory.getLogger(DockerWorkspaceContainerRuntime.class);
    private static final int STOP_TIMEOUT_SECONDS = 10;
    private static final int MAX_ONE_SHOT_OUTPUT_BYTES = 64 * 1024;

    private static final java.util.regex.Pattern EXITED_STATUS = java.util.regex.Pattern.compile("^Exited \\((-?\\d+)\\)");

    private final DockerClient dockerClient;
    /** Only objects labelled with this installation's id are ever touched. */
    /** J1: AppArmor / seccomp options added to every container. */
    private final List<String> confinementOptions;
    private final RuntimeInstanceProperties runtimeInstanceProperties;

    public DockerWorkspaceContainerRuntime(WorkspaceRuntimeProperties workspaceRuntimeProperties,
                                           RuntimeInstanceProperties runtimeInstanceProperties) {
        this(workspaceRuntimeProperties, runtimeInstanceProperties, ContainerSecurityProperties.none());
    }

    @Autowired
    public DockerWorkspaceContainerRuntime(WorkspaceRuntimeProperties workspaceRuntimeProperties,
                                           RuntimeInstanceProperties runtimeInstanceProperties,
                                           ContainerSecurityProperties containerSecurityProperties) {
        this(createDockerClient(workspaceRuntimeProperties.dockerHost()), runtimeInstanceProperties,
                containerSecurityProperties);
    }

    DockerWorkspaceContainerRuntime(DockerClient dockerClient, RuntimeInstanceProperties runtimeInstanceProperties) {
        this(dockerClient, runtimeInstanceProperties, ContainerSecurityProperties.none());
    }

    DockerWorkspaceContainerRuntime(DockerClient dockerClient, RuntimeInstanceProperties runtimeInstanceProperties,
                                    ContainerSecurityProperties containerSecurityProperties) {
        this.dockerClient = dockerClient;
        this.runtimeInstanceProperties = runtimeInstanceProperties;
        this.confinementOptions = confinementOptionsOf(containerSecurityProperties);
    }

    /** J1: "apparmor=…" and "seccomp=<json>" for every container (the seccomp file is read once, at start). */
    static List<String> confinementOptionsOf(ContainerSecurityProperties properties) {
        List<String> options = new java.util.ArrayList<>();
        if (!properties.appArmorProfile().isBlank()) {
            if (!properties.appArmorProfile().matches("^[A-Za-z0-9._/-]{1,100}$")) {
                throw new IllegalArgumentException("securedev.runtime.security.app-armor-profile is not a profile name");
            }
            options.add("apparmor=" + properties.appArmorProfile());
        }
        if (!properties.seccompProfilePath().isBlank()) {
            try {
                options.add("seccomp=" + java.nio.file.Files.readString(java.nio.file.Path.of(properties.seccompProfilePath())));
            } catch (java.io.IOException unreadable) {
                throw new IllegalStateException("The seccomp profile file could not be read");
            }
        }
        return List.copyOf(options);
    }

    private List<String> withConfinement(List<String> securityOptions) {
        List<String> all = new java.util.ArrayList<>(securityOptions);
        all.addAll(confinementOptions);
        return all;
    }

    @Override
    public DockerHostSecurity dockerHostSecurity() {
        try {
            com.github.dockerjava.api.model.Info info = dockerClient.infoCmd().exec();
            List<String> options = info.getSecurityOptions() == null ? List.of() : info.getSecurityOptions();
            return new DockerHostSecurity(
                    options.stream().anyMatch(option -> option.contains("name=rootless")),
                    options.stream().anyMatch(option -> option.contains("name=seccomp")),
                    options.stream().anyMatch(option -> option.contains("name=apparmor")),
                    String.valueOf(info.getOperatingSystem()), String.valueOf(info.getKernelVersion()));
        } catch (DockerException dockerFailure) {
            throw failure("read Docker info", dockerFailure);
        }
    }

    /** Lazy: nothing connects until the first call, so the app starts even when Docker is down. */
    private static DockerClient createDockerClient(String dockerHost) {
        DockerClientConfig dockerClientConfig = DefaultDockerClientConfig.createDefaultConfigBuilder()
                .withDockerHost(dockerHost)
                .build();
        ApacheDockerHttpClient dockerHttpClient = new ApacheDockerHttpClient.Builder()
                .dockerHost(dockerClientConfig.getDockerHost())
                .sslConfig(dockerClientConfig.getSSLConfig())
                .maxConnections(50)
                .connectionTimeout(Duration.ofSeconds(5))
                .build();
        return DockerClientImpl.getInstance(dockerClientConfig, dockerHttpClient);
    }

    @PreDestroy
    void closeDockerClient() {
        try {
            dockerClient.close();
        } catch (IOException ioException) {
            LOGGER.warn("Docker client did not close cleanly ({})", ioException.getClass().getSimpleName());
        }
    }

    @Override
    public String createContainer(WorkspaceContainerSpec workspaceContainerSpec) {
        try {
            CreateContainerResponse createContainerResponse = dockerClient
                    .createContainerCmd(workspaceContainerSpec.imageName())
                    .withName(workspaceContainerSpec.containerName())
                    .withUser(workspaceContainerSpec.containerUser())
                    .withWorkingDir(workspaceContainerSpec.workingDirectory())
                    .withCmd(workspaceContainerSpec.command())
                    .withEnv(workspaceContainerSpec.environment())
                    .withLabels(withInstanceLabel(workspaceContainerSpec.labels()))
                    .withHostName("workspace")
                    .withNetworkDisabled(WorkspaceContainerSpecFactoryImpl.NETWORK_MODE_NONE
                            .equals(workspaceContainerSpec.networkMode()))
                    .withHostConfig(hostConfigOf(workspaceContainerSpec)
                            .withSecurityOpts(withConfinement(workspaceContainerSpec.securityOptions())))
                    .exec();
            return createContainerResponse.getId();
        } catch (NotFoundException notFoundException) {
            throw new WorkspaceContainerRuntimeException("Workspace image is not available");
        } catch (DockerException | IllegalStateException dockerFailure) {
            throw failure("create container", dockerFailure);
        }
    }

    private static HostConfig hostConfigOf(WorkspaceContainerSpec workspaceContainerSpec) {
        List<Mount> mounts = workspaceContainerSpec.mounts().stream()
                .map(workspaceContainerMount -> new Mount()
                        .withType(MountType.BIND)
                        .withSource(workspaceContainerMount.hostPath().toString())
                        .withTarget(workspaceContainerMount.containerPath())
                        .withReadOnly(workspaceContainerMount.readOnly()))
                .toList();
        Capability[] droppedCapabilities = workspaceContainerSpec.droppedCapabilities().stream()
                .map(Capability::valueOf)
                .toArray(Capability[]::new);
        return HostConfig.newHostConfig()
                .withNetworkMode(workspaceContainerSpec.networkMode())
                .withExtraHosts(workspaceContainerSpec.extraHosts().toArray(String[]::new))
                .withCapDrop(droppedCapabilities)
                .withSecurityOpts(workspaceContainerSpec.securityOptions())
                .withReadonlyRootfs(workspaceContainerSpec.readOnlyRootFilesystem())
                .withTmpFs(workspaceContainerSpec.tmpfsMounts())
                .withMounts(mounts)
                .withNanoCPUs(workspaceContainerSpec.nanoCpus())
                .withMemory(workspaceContainerSpec.memoryBytes())
                .withMemorySwap(workspaceContainerSpec.memorySwapBytes())
                .withPidsLimit(workspaceContainerSpec.pidsLimit())
                .withPrivileged(false)
                .withInit(true)
                .withIpcMode("private");
    }

    @Override
    public void startContainer(String containerId) {
        requireManagedContainer(containerId);
        try {
            dockerClient.startContainerCmd(containerId).exec();
        } catch (NotModifiedException alreadyRunning) {
            // Already running: nothing to do.
        } catch (DockerException dockerFailure) {
            throw failure("start container", dockerFailure);
        }
    }

    @Override
    public void stopContainer(String containerId) {
        if (findContainer(containerId).isEmpty()) {
            return;
        }
        try {
            dockerClient.stopContainerCmd(containerId).withTimeout(STOP_TIMEOUT_SECONDS).exec();
        } catch (NotModifiedException | NotFoundException alreadyStoppedOrGone) {
            // Nothing to stop.
        } catch (DockerException dockerFailure) {
            throw failure("stop container", dockerFailure);
        }
    }

    @Override
    public void removeContainer(String containerId) {
        if (findContainer(containerId).isEmpty()) {
            return;
        }
        try {
            dockerClient.removeContainerCmd(containerId).withForce(true).withRemoveVolumes(true).exec();
        } catch (NotFoundException alreadyGone) {
            // Nothing to remove.
        } catch (DockerException dockerFailure) {
            throw failure("remove container", dockerFailure);
        }
    }

    @Override
    public Optional<WorkspaceContainerSummary> findContainer(String containerId) {
        if (containerId == null || containerId.isBlank()) {
            return Optional.empty();
        }
        try {
            InspectContainerResponse inspectContainerResponse = dockerClient.inspectContainerCmd(containerId).exec();
            Map<String, String> labels = inspectContainerResponse.getConfig().getLabels();
            if (!isManaged(labels)) {
                return Optional.empty();
            }
            boolean running = Boolean.TRUE.equals(inspectContainerResponse.getState().getRunning());
            return Optional.of(new WorkspaceContainerSummary(inspectContainerResponse.getId(),
                    labels.get(WorkspaceContainerLabels.WORKSPACE_ID), companyIdOf(labels), running,
                    parseInstant(inspectContainerResponse.getCreated())));
        } catch (NotFoundException notFoundException) {
            return Optional.empty();
        } catch (DockerException dockerFailure) {
            throw failure("inspect container", dockerFailure);
        }
    }

    @Override
    public List<WorkspaceContainerSummary> findWorkspaceContainers(Long companyId, String workspaceId) {
        return listContainersLabelled(Map.of(
                WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                WorkspaceContainerLabels.WORKSPACE_ID, workspaceId)).stream()
                .filter(container -> isOfCompany(container.companyId(), companyId))
                .toList();
    }

    /** Feature O1: this company's objects, plus unlabelled ones from before Feature O (so they get replaced). */
    private static boolean isOfCompany(Long labelledCompanyId, Long companyId) {
        return labelledCompanyId == null || labelledCompanyId.equals(companyId);
    }

    @Override
    public List<WorkspaceContainerSummary> findManagedContainers() {
        return listContainersLabelled(Map.of(
                WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE));
    }

    private List<WorkspaceContainerSummary> listContainersLabelled(Map<String, String> labelFilter) {
        try {
            List<Container> containers = dockerClient.listContainersCmd()
                    .withShowAll(true)
                    .withLabelFilter(labelFilter)
                    .exec();
            return containers.stream()
                    .filter(container -> isManaged(container.getLabels()))
                    .map(container -> new WorkspaceContainerSummary(container.getId(),
                            container.getLabels().get(WorkspaceContainerLabels.WORKSPACE_ID),
                            companyIdOf(container.getLabels()),
                            "running".equals(container.getState()),
                            Instant.ofEpochSecond(container.getCreated())))
                    .toList();
        } catch (DockerException dockerFailure) {
            throw failure("list containers", dockerFailure);
        }
    }

    @Override
    public WorkspaceShellSession openInteractiveShell(String containerId, int columns, int rows,
                                                      WorkspaceShellOutputListener workspaceShellOutputListener) {
        WorkspaceContainerSummary workspaceContainerSummary = requireManagedContainer(containerId);
        if (!workspaceContainerSummary.running()) {
            throw new WorkspaceContainerRuntimeException("Workspace container is not running");
        }
        try {
            ExecCreateCmdResponse execCreateCmdResponse = dockerClient.execCreateCmd(containerId)
                    .withUser(WorkspaceContainerSpecFactoryImpl.CONTAINER_USER)
                    .withWorkingDir(WorkspaceContainerSpecFactoryImpl.WORKSPACE_CONTAINER_PATH)
                    .withAttachStdin(true)
                    .withAttachStdout(true)
                    .withAttachStderr(true)
                    .withTty(true)
                    .withCmd("bash", "-l")
                    .exec();
            return DockerWorkspaceShellSession.start(dockerClient, execCreateCmdResponse.getId(),
                    columns, rows, workspaceShellOutputListener);
        } catch (DockerException dockerFailure) {
            throw failure("open shell", dockerFailure);
        }
    }

    @Override
    public OneShotContainerResult runOneShotContainer(WorkspaceContainerSpec workspaceContainerSpec, Duration timeout) {
        String containerId = createContainer(workspaceContainerSpec);
        try {
            startContainer(containerId);
            int exitCode = awaitExitCode(containerId, timeout);
            return new OneShotContainerResult(exitCode, readStandardOutput(containerId));
        } finally {
            removeContainer(containerId);
        }
    }

    private int awaitExitCode(String containerId, Duration timeout) {
        try {
            Integer exitCode = dockerClient.waitContainerCmd(containerId)
                    .exec(new WaitContainerResultCallback())
                    .awaitStatusCode(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return exitCode == null ? -1 : exitCode;
        } catch (DockerClientException timedOut) {
            LOGGER.warn("One-shot container ran longer than {}", timeout);
            throw new WorkspaceContainerRuntimeException("Installer timed out");
        } catch (DockerException dockerFailure) {
            throw failure("wait for container", dockerFailure);
        }
    }

    /** Stdout only, capped; never logged. */
    private String readStandardOutput(String containerId) {
        ByteArrayOutputStream standardOutput = new ByteArrayOutputStream();
        try {
            dockerClient.logContainerCmd(containerId)
                    .withStdOut(true)
                    .withStdErr(false)
                    .withTailAll()
                    .exec(new ResultCallback.Adapter<Frame>() {
                        @Override
                        public void onNext(Frame frame) {
                            byte[] payload = frame.getPayload();
                            synchronized (standardOutput) {
                                if (payload != null && standardOutput.size() + payload.length <= MAX_ONE_SHOT_OUTPUT_BYTES) {
                                    standardOutput.writeBytes(payload);
                                }
                            }
                        }
                    })
                    .awaitCompletion(30, TimeUnit.SECONDS);
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
        } catch (DockerException dockerFailure) {
            throw failure("read container output", dockerFailure);
        }
        synchronized (standardOutput) {
            return standardOutput.toString(StandardCharsets.UTF_8);
        }
    }

    @Override
    public String dockerArchitecture() {
        try {
            return dockerClient.infoCmd().exec().getArchitecture();
        } catch (DockerException | IllegalStateException dockerFailure) {
            throw failure("read Docker info", dockerFailure);
        }
    }

    // ---------- Feature I2: networks and long-running service containers ----------

    @Override
    public String createNetwork(String networkName, boolean internal, Map<String, String> labels) {
        Optional<Network> existingNetwork = findNetworkByName(networkName);
        if (existingNetwork.isPresent()) {
            if (!isManaged(existingNetwork.get().getLabels())) {
                throw new WorkspaceContainerRuntimeException("A network with this name is not managed by SecureDev");
            }
            return existingNetwork.get().getId();
        }
        Map<String, String> networkLabels = withInstanceLabel(labels);
        try {
            return dockerClient.createNetworkCmd()
                    .withName(networkName)
                    .withDriver("bridge")
                    .withInternal(internal)
                    .withAttachable(false)
                    .withEnableIpv6(false)
                    .withCheckDuplicate(true)
                    .withLabels(networkLabels)
                    .exec()
                    .getId();
        } catch (DockerException dockerFailure) {
            throw failure("create network", dockerFailure);
        }
    }

    @Override
    public void connectContainerToNetwork(String containerId, String networkName, List<String> aliases) {
        requireManagedContainer(containerId);
        Network managedNetwork = requireManagedNetwork(networkName);
        if (connectedNetworkNamesOf(containerId).contains(networkName)) {
            return;
        }
        try {
            dockerClient.connectToNetworkCmd()
                    .withNetworkId(managedNetwork.getId())
                    .withContainerId(containerId)
                    .withContainerNetwork(new ContainerNetwork().withAliases(aliases))
                    .exec();
        } catch (DockerException dockerFailure) {
            throw failure("connect container to network", dockerFailure);
        }
    }

    @Override
    public void disconnectContainerFromNetwork(String containerId, String networkName) {
        if (findContainer(containerId).isEmpty() || !connectedNetworkNamesOf(containerId).contains(networkName)) {
            return;
        }
        Network managedNetwork = requireManagedNetwork(networkName);
        try {
            dockerClient.disconnectFromNetworkCmd()
                    .withNetworkId(managedNetwork.getId())
                    .withContainerId(containerId)
                    .withForce(true)
                    .exec();
        } catch (NotFoundException alreadyGone) {
            // Nothing to disconnect.
        } catch (DockerException dockerFailure) {
            throw failure("disconnect container from network", dockerFailure);
        }
    }

    @Override
    public void removeNetwork(String networkName) {
        Optional<Network> existingNetwork = findNetworkByName(networkName);
        if (existingNetwork.isEmpty()) {
            return;
        }
        if (!isManaged(existingNetwork.get().getLabels())) {
            throw new WorkspaceContainerRuntimeException("A network with this name is not managed by SecureDev");
        }
        try {
            Network inspectedNetwork = dockerClient.inspectNetworkCmd().withNetworkId(existingNetwork.get().getId()).exec();
            if (inspectedNetwork.getContainers() != null) {
                for (String connectedContainerId : inspectedNetwork.getContainers().keySet()) {
                    dockerClient.disconnectFromNetworkCmd().withNetworkId(inspectedNetwork.getId())
                            .withContainerId(connectedContainerId).withForce(true).exec();
                }
            }
            dockerClient.removeNetworkCmd(inspectedNetwork.getId()).exec();
        } catch (NotFoundException alreadyGone) {
            // Nothing to remove.
        } catch (DockerException dockerFailure) {
            throw failure("remove network", dockerFailure);
        }
    }

    @Override
    public List<ManagedNetworkSummary> findManagedNetworks() {
        try {
            return dockerClient.listNetworksCmd()
                    .withFilter("label", List.of(WorkspaceContainerLabels.MANAGED_BY + "=" + WorkspaceContainerLabels.MANAGED_BY_VALUE))
                    .exec().stream()
                    .filter(network -> isManaged(network.getLabels()))
                    .map(DockerWorkspaceContainerRuntime::summaryOf)
                    .toList();
        } catch (DockerException dockerFailure) {
            throw failure("list networks", dockerFailure);
        }
    }

    @Override
    public String startInfrastructureContainer(InfrastructureContainerSpec infrastructureContainerSpec) {
        String containerId;
        try {
            containerId = dockerClient.createContainerCmd(infrastructureContainerSpec.imageName())
                    .withName(infrastructureContainerSpec.containerName())
                    .withExposedPorts(infrastructureContainerSpec.loopbackPublishedPorts().stream()
                            .map(ExposedPort::tcp).toList())
                    .withUser(infrastructureContainerSpec.containerUser())
                    .withEnv(infrastructureContainerSpec.environment())
                    .withLabels(withInstanceLabel(infrastructureContainerSpec.labels()))
                    .withHostName(infrastructureContainerSpec.role())
                    .withAliases(infrastructureContainerSpec.networkAliases())
                    .withHostConfig(hostConfigOf(infrastructureContainerSpec))
                    .exec()
                    .getId();
        } catch (NotFoundException notFoundException) {
            throw new WorkspaceContainerRuntimeException("Service image is not available");
        } catch (DockerException | IllegalStateException dockerFailure) {
            throw failure("create service container", dockerFailure);
        }
        startContainer(containerId);
        return containerId;
    }

    private HostConfig hostConfigOf(InfrastructureContainerSpec infrastructureContainerSpec) {
        List<Mount> mounts = infrastructureContainerSpec.mounts().stream()
                .map(mount -> new Mount()
                        .withType(MountType.BIND)
                        .withSource(mount.hostPath().toString())
                        .withTarget(mount.containerPath())
                        .withReadOnly(mount.readOnly()))
                .toList();
        Capability[] droppedCapabilities = infrastructureContainerSpec.droppedCapabilities().stream()
                .map(Capability::valueOf)
                .toArray(Capability[]::new);
        return HostConfig.newHostConfig()
                .withNetworkMode(infrastructureContainerSpec.networkName())
                .withCapDrop(droppedCapabilities)
                .withSecurityOpts(withConfinement(infrastructureContainerSpec.securityOptions()))
                .withReadonlyRootfs(true)
                .withTmpFs(infrastructureContainerSpec.tmpfsMounts())
                .withMounts(mounts)
                .withSysctls(infrastructureContainerSpec.sysctls())
                .withNanoCPUs(infrastructureContainerSpec.nanoCpus())
                .withMemory(infrastructureContainerSpec.memoryBytes())
                .withMemorySwap(infrastructureContainerSpec.memorySwapBytes())
                .withPidsLimit(infrastructureContainerSpec.pidsLimit())
                .withPrivileged(false)
                .withInit(true)
                .withIpcMode("private")
                // Feature I4: published on 127.0.0.1 ONLY (never 0.0.0.0), on a host port Docker chooses.
                .withPortBindings(infrastructureContainerSpec.loopbackPublishedPorts().stream()
                        .map(containerPort -> new PortBinding(Ports.Binding.bindIp(LOOPBACK_ADDRESS),
                                ExposedPort.tcp(containerPort)))
                        .toList());
    }

    @Override
    public List<WorkspaceContainerSummary> findInfrastructureContainers(String role) {
        return listContainersLabelled(Map.of(
                WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                WorkspaceContainerLabels.KIND, WorkspaceContainerLabels.KIND_INFRASTRUCTURE,
                WorkspaceContainerLabels.ROLE, role));
    }

    @Override
    public ContainerHealth containerHealth(String containerId) {
        if (containerId == null || containerId.isBlank()) {
            return ContainerHealth.MISSING;
        }
        try {
            InspectContainerResponse inspectContainerResponse = dockerClient.inspectContainerCmd(containerId).exec();
            if (!isManaged(inspectContainerResponse.getConfig().getLabels())) {
                return ContainerHealth.MISSING;
            }
            InspectContainerResponse.ContainerState containerState = inspectContainerResponse.getState();
            if (!Boolean.TRUE.equals(containerState.getRunning())) {
                return ContainerHealth.NOT_RUNNING;
            }
            var healthState = containerState.getHealth(); // docker-java's health type
            if (healthState == null || healthState.getStatus() == null) {
                return ContainerHealth.NO_HEALTHCHECK;
            }
            return switch (healthState.getStatus()) {
                case "healthy" -> ContainerHealth.HEALTHY;
                case "unhealthy" -> ContainerHealth.UNHEALTHY;
                default -> ContainerHealth.STARTING;
            };
        } catch (NotFoundException notFoundException) {
            return ContainerHealth.MISSING;
        } catch (DockerException dockerFailure) {
            throw failure("inspect container health", dockerFailure);
        }
    }

    @Override
    public Optional<String> imageIdOf(String imageName) {
        try {
            return Optional.ofNullable(dockerClient.inspectImageCmd(imageName).exec().getId());
        } catch (NotFoundException notPresent) {
            return Optional.empty();
        } catch (DockerException dockerFailure) {
            throw failure("inspect image", dockerFailure);
        }
    }

    @Override
    public void ensureImagePresent(String imageReferenceByDigest) {
        int at = imageReferenceByDigest == null ? -1 : imageReferenceByDigest.indexOf("@sha256:");
        if (at <= 0) {
            throw new WorkspaceContainerRuntimeException("Service images are pulled by digest only");
        }
        try {
            dockerClient.inspectImageCmd(imageReferenceByDigest).exec();
            return;
        } catch (NotFoundException notPresent) {
            // pull below
        } catch (DockerException dockerFailure) {
            throw failure("inspect image", dockerFailure);
        }
        try {
            dockerClient.pullImageCmd(imageReferenceByDigest.substring(0, at))
                    .withTag(imageReferenceByDigest.substring(at + 1))
                    .exec(new com.github.dockerjava.api.command.PullImageResultCallback())
                    .awaitCompletion(15, TimeUnit.MINUTES);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new WorkspaceContainerRuntimeException("Image pull was interrupted");
        } catch (DockerException | DockerClientException dockerFailure) {
            throw failure("pull image", dockerFailure instanceof DockerException dockerException
                    ? dockerException : new IllegalStateException("pull failed"));
        }
    }

    @Override
    public String startServiceContainer(ServiceContainerSpec serviceContainerSpec) {
        String containerId;
        try {
            containerId = dockerClient.createContainerCmd(serviceContainerSpec.imageReference())
                    .withName(serviceContainerSpec.containerName())
                    .withUser(serviceContainerSpec.containerUser())
                    .withCmd(serviceContainerSpec.command())
                    .withEnv(serviceContainerSpec.environment())
                    .withLabels(withInstanceLabel(serviceContainerSpec.labels()))
                    .withHostConfig(hostConfigOf(serviceContainerSpec))
                    .exec()
                    .getId();
        } catch (NotFoundException notFoundException) {
            throw new WorkspaceContainerRuntimeException("Service image is not available");
        } catch (DockerException | IllegalStateException dockerFailure) {
            throw failure("create service", dockerFailure);
        }
        startContainer(containerId);
        return containerId;
    }

    /** Shares the workspace container's network namespace: no own network, no ports, no hostname. */
    private HostConfig hostConfigOf(ServiceContainerSpec serviceContainerSpec) {
        List<Mount> mounts = serviceContainerSpec.mounts().stream()
                .map(mount -> new Mount()
                        .withType(MountType.BIND)
                        .withSource(mount.hostPath().toString())
                        .withTarget(mount.containerPath())
                        .withReadOnly(mount.readOnly()))
                .toList();
        Capability[] droppedCapabilities = serviceContainerSpec.droppedCapabilities().stream()
                .map(Capability::valueOf)
                .toArray(Capability[]::new);
        return HostConfig.newHostConfig()
                .withNetworkMode(serviceContainerSpec.networkMode())
                .withCapDrop(droppedCapabilities)
                .withSecurityOpts(withConfinement(serviceContainerSpec.securityOptions()))
                .withReadonlyRootfs(true)
                .withTmpFs(serviceContainerSpec.tmpfsMounts())
                .withMounts(mounts)
                .withNanoCPUs(serviceContainerSpec.nanoCpus())
                .withMemory(serviceContainerSpec.memoryBytes())
                .withMemorySwap(serviceContainerSpec.memorySwapBytes())
                .withPidsLimit(serviceContainerSpec.pidsLimit())
                .withPrivileged(false)
                .withInit(true)
                .withIpcMode("private");
    }

    @Override
    public List<WorkspaceServiceContainerSummary> findWorkspaceServiceContainers(Long companyId, String workspaceId) {
        try {
            return dockerClient.listContainersCmd()
                    .withShowAll(true)
                    .withLabelFilter(Map.of(
                            WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                            WorkspaceContainerLabels.KIND, WorkspaceContainerLabels.KIND_WORKSPACE_SERVICE,
                            WorkspaceContainerLabels.WORKSPACE_ID, workspaceId))
                    .exec().stream()
                    .filter(container -> isManaged(container.getLabels())
                            && isOfCompany(companyIdOf(container.getLabels()), companyId))
                    .map(container -> new WorkspaceServiceContainerSummary(container.getId(), workspaceId,
                            container.getLabels().get(WorkspaceContainerLabels.SERVICE_ALIAS),
                            container.getLabels().get(WorkspaceContainerLabels.SERVICE_NETWORK_CONTAINER),
                            container.getLabels().get(WorkspaceContainerLabels.SERVICE_FINGERPRINT),
                            "running".equals(container.getState()), exitCodeOf(container.getStatus())))
                    .toList();
        } catch (DockerException dockerFailure) {
            throw failure("list service containers", dockerFailure);
        }
    }

    /** "Exited (1) 3 minutes ago" → 1; anything else → null. */
    private static Integer exitCodeOf(String dockerStatus) {
        if (dockerStatus == null) {
            return null;
        }
        java.util.regex.Matcher exited = EXITED_STATUS.matcher(dockerStatus);
        return exited.find() ? Integer.valueOf(exited.group(1)) : null;
    }

    @Override
    public ContainerCommandResult runCommandInContainer(String containerId, String containerUser, String workingDirectory,
                                                        List<String> command, Duration timeout, int maxOutputBytes) {
        return runCommandInContainer(containerId, containerUser, workingDirectory, command, timeout, maxOutputBytes,
                keptOutput -> { });
    }

    @Override
    public ContainerCommandResult runCommandInContainer(String containerId, String containerUser, String workingDirectory,
                                                        List<String> command, Duration timeout, int maxOutputBytes,
                                                        java.util.function.Consumer<byte[]> outputListener) {
        WorkspaceContainerSummary container = requireManagedContainer(containerId);
        if (!container.running()) {
            throw new WorkspaceContainerRuntimeException("Container is not running");
        }
        long timeoutSeconds = Math.max(1, timeout.toSeconds());
        List<String> limitedCommand = new java.util.ArrayList<>(List.of("timeout", "--kill-after=10s",
                timeoutSeconds + "s"));
        limitedCommand.addAll(command);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        boolean[] truncated = {false};
        try {
            String execId = dockerClient.execCreateCmd(containerId)
                    .withUser(containerUser)
                    .withWorkingDir(workingDirectory)
                    .withAttachStdout(true)
                    .withAttachStderr(true)
                    .withCmd(limitedCommand.toArray(String[]::new))
                    .exec()
                    .getId();
            boolean finished = dockerClient.execStartCmd(execId).exec(new ResultCallback.Adapter<Frame>() {
                @Override
                public void onNext(Frame frame) {
                    byte[] payload = frame.getPayload();
                    synchronized (output) {
                        if (payload == null) {
                            return;
                        }
                        int room = maxOutputBytes - output.size();
                        if (payload.length > room) {
                            truncated[0] = true;
                        }
                        if (room > 0) {
                            int kept = Math.min(room, payload.length);
                            output.write(payload, 0, kept);
                            outputListener.accept(java.util.Arrays.copyOf(payload, kept));
                        }
                    }
                }
            }).awaitCompletion(timeoutSeconds + 30, TimeUnit.SECONDS);
            Long exitCode = dockerClient.inspectExecCmd(execId).exec().getExitCodeLong();
            int code = exitCode == null ? -1 : exitCode.intValue();
            boolean timedOut = !finished || code == 124 || code == 137;
            synchronized (output) {
                return new ContainerCommandResult(code, utf8Prefix(output.toByteArray()), truncated[0], timedOut);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new WorkspaceContainerRuntimeException("Command was interrupted");
        } catch (DockerException dockerFailure) {
            if (isPaused(containerId)) {
                throw new WorkspaceContainerPausedException(); // C2 fix: the caller waits for the git pause and retries
            }
            throw failure("run command", dockerFailure);
        }
    }

    @Override
    public ContainerFileHelperResult runFileHelper(String containerId, List<String> helperArguments,
                                                   byte[] standardInput, Duration timeout, int maxOutputBytes) {
        WorkspaceContainerSummary container = requireManagedContainer(containerId);
        if (!container.running()) {
            throw new WorkspaceContainerRuntimeException("Container is not running");
        }
        long timeoutSeconds = Math.max(1, timeout.toSeconds());
        List<String> limitedCommand = new java.util.ArrayList<>(List.of("timeout", "--kill-after=5s",
                timeoutSeconds + "s", FILE_HELPER_PATH));
        limitedCommand.addAll(helperArguments);
        boolean sendsInput = standardInput != null && standardInput.length > 0;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        boolean[] truncated = {false};
        try {
            String execId = dockerClient.execCreateCmd(containerId)
                    .withUser(FILE_HELPER_USER)
                    .withWorkingDir("/")
                    .withAttachStdin(sendsInput)
                    .withAttachStdout(true)
                    .withAttachStderr(true)
                    .withCmd(limitedCommand.toArray(String[]::new))
                    .exec()
                    .getId();
            var execStart = dockerClient.execStartCmd(execId);
            if (sendsInput) {
                execStart.withStdIn(new java.io.ByteArrayInputStream(standardInput));
            }
            boolean finished = execStart.exec(new ResultCallback.Adapter<Frame>() {
                @Override
                public void onNext(Frame frame) {
                    // stdout only: the helper's stderr is never shown or kept.
                    if (frame.getStreamType() != StreamType.STDOUT || frame.getPayload() == null) {
                        return;
                    }
                    byte[] payload = frame.getPayload();
                    synchronized (output) {
                        int room = maxOutputBytes - output.size();
                        if (payload.length > room) {
                            truncated[0] = true;
                        }
                        if (room > 0) {
                            output.write(payload, 0, Math.min(room, payload.length));
                        }
                    }
                }
            }).awaitCompletion(timeoutSeconds + 10, TimeUnit.SECONDS);
            Long exitCode = dockerClient.inspectExecCmd(execId).exec().getExitCodeLong();
            int code = exitCode == null ? -1 : exitCode.intValue();
            boolean timedOut = !finished || code == 124 || code == 137;
            synchronized (output) {
                return new ContainerFileHelperResult(code, output.toByteArray(), truncated[0], timedOut);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new WorkspaceContainerRuntimeException("File helper was interrupted");
        } catch (DockerException dockerFailure) {
            throw failure("run file helper", dockerFailure);
        }
    }

    @Override
    public boolean runsCurrentImage(String containerId) {
        try {
            InspectContainerResponse container = dockerClient.inspectContainerCmd(containerId).exec();
            if (!isManaged(container.getConfig().getLabels())) {
                throw new WorkspaceContainerRuntimeException("Not a SecureDev container");
            }
            return imageIdOf(container.getConfig().getImage())
                    .map(currentImageId -> currentImageId.equals(container.getImageId()))
                    .orElse(true);
        } catch (NotFoundException gone) {
            throw new WorkspaceContainerRuntimeException("Container is gone");
        } catch (DockerException dockerFailure) {
            throw failure("inspect container", dockerFailure);
        }
    }

    @Override
    public void pauseContainer(String containerId) {
        requireManagedContainer(containerId);
        try {
            dockerClient.pauseContainerCmd(containerId).exec();
        } catch (DockerException dockerFailure) {
            throw failure("pause container", dockerFailure);
        }
    }

    @Override
    public void unpauseContainer(String containerId) {
        try {
            if (findContainer(containerId).isEmpty()) {
                return;
            }
            InspectContainerResponse.ContainerState state = dockerClient.inspectContainerCmd(containerId).exec().getState();
            if (Boolean.TRUE.equals(state.getPaused())) {
                dockerClient.unpauseContainerCmd(containerId).exec();
            }
        } catch (NotFoundException gone) {
            // Nothing to continue.
        } catch (DockerException dockerFailure) {
            throw failure("unpause container", dockerFailure);
        }
    }

    @Override
    public List<String> findPausedManagedContainerIds() {
        try {
            return dockerClient.listContainersCmd()
                    .withShowAll(true)
                    .withStatusFilter(List.of("paused"))
                    .withLabelFilter(Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE))
                    .exec().stream()
                    .filter(container -> isManaged(container.getLabels()))
                    .map(Container::getId)
                    .toList();
        } catch (DockerException dockerFailure) {
            throw failure("list paused containers", dockerFailure);
        }
    }

    @Override
    public Optional<String> imageLabelOf(String imageName, String labelName) {
        try {
            var imageConfig = dockerClient.inspectImageCmd(imageName).exec().getConfig();
            Map<String, String> labels = imageConfig == null ? null : imageConfig.getLabels();
            return Optional.ofNullable(labels == null ? null : labels.get(labelName));
        } catch (NotFoundException notPresent) {
            return Optional.empty();
        } catch (DockerException dockerFailure) {
            throw failure("inspect image", dockerFailure);
        }
    }

    /** Never cuts a UTF-8 character in half. */
    private static String utf8Prefix(byte[] bytes) {
        java.nio.charset.CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE);
        int end = bytes.length;
        // Drop an incomplete trailing sequence (at most 3 bytes).
        for (int back = 1; back <= 3 && end - back >= 0; back++) {
            int lead = bytes[end - back] & 0xff;
            if ((lead & 0xc0) == 0xc0) {
                int needed = (lead & 0xe0) == 0xc0 ? 2 : (lead & 0xf0) == 0xe0 ? 3 : 4;
                if (back < needed) {
                    end -= back;
                }
                break;
            }
            if ((lead & 0x80) == 0) {
                break;
            }
        }
        try {
            return decoder.decode(java.nio.ByteBuffer.wrap(bytes, 0, end)).toString();
        } catch (java.nio.charset.CharacterCodingException impossible) {
            return new String(bytes, 0, end, StandardCharsets.UTF_8);
        }
    }

    @Override
    public void reopenServiceLogs(String containerId) {
        Optional<WorkspaceContainerSummary> serviceContainer = findContainer(containerId);
        if (serviceContainer.isEmpty() || !serviceContainer.get().running()) {
            return;
        }
        try {
            dockerClient.killContainerCmd(containerId).withSignal("USR1").exec();
        } catch (NotFoundException | NotModifiedException goneOrStopped) {
            // Nothing to signal.
        } catch (DockerException dockerFailure) {
            throw failure("signal service container", dockerFailure);
        }
    }

    private Optional<Network> findNetworkByName(String networkName) {
        try {
            // The name filter matches substrings: keep only the exact name.
            return dockerClient.listNetworksCmd().withNameFilter(networkName).exec().stream()
                    .filter(network -> networkName.equals(network.getName()))
                    .findFirst();
        } catch (DockerException dockerFailure) {
            throw failure("find network", dockerFailure);
        }
    }

    @Override
    public Optional<String> containerAddressOn(String containerId, String networkName) {
        requireManagedContainer(containerId);
        requireManagedNetwork(networkName);
        try {
            InspectContainerResponse inspectContainerResponse = dockerClient.inspectContainerCmd(containerId).exec();
            if (inspectContainerResponse.getNetworkSettings() == null
                    || inspectContainerResponse.getNetworkSettings().getNetworks() == null) {
                return Optional.empty();
            }
            return Optional.ofNullable(inspectContainerResponse.getNetworkSettings().getNetworks().get(networkName))
                    .map(ContainerNetwork::getIpAddress)
                    .filter(address -> !address.isBlank());
        } catch (NotFoundException notFoundException) {
            return Optional.empty();
        } catch (DockerException dockerFailure) {
            throw failure("inspect container address", dockerFailure);
        }
    }

    @Override
    public Optional<Integer> loopbackPublishedPortOf(String containerId, int containerPort) {
        requireManagedContainer(containerId);
        try {
            InspectContainerResponse inspectContainerResponse = dockerClient.inspectContainerCmd(containerId).exec();
            if (inspectContainerResponse.getNetworkSettings() == null
                    || inspectContainerResponse.getNetworkSettings().getPorts() == null) {
                return Optional.empty();
            }
            Ports.Binding[] bindings = inspectContainerResponse.getNetworkSettings().getPorts().getBindings()
                    .get(ExposedPort.tcp(containerPort));
            if (bindings == null) {
                return Optional.empty();
            }
            for (Ports.Binding binding : bindings) {
                if (LOOPBACK_ADDRESS.equals(binding.getHostIp()) && binding.getHostPortSpec() != null) {
                    return Optional.of(Integer.parseInt(binding.getHostPortSpec()));
                }
            }
            return Optional.empty();
        } catch (NotFoundException notFoundException) {
            return Optional.empty();
        } catch (NumberFormatException | DockerException inspectFailure) {
            throw new WorkspaceContainerRuntimeException("Could not read the published port");
        }
    }

    @Override
    public void reloadInfrastructureContainer(String containerId) {
        WorkspaceContainerSummary managedContainer = requireManagedContainer(containerId);
        if (managedContainer.workspaceId() != null) {
            throw new WorkspaceContainerRuntimeException("Only service containers are reloaded");
        }
        try {
            dockerClient.killContainerCmd(containerId).withSignal("HUP").exec();
        } catch (DockerException dockerFailure) {
            throw failure("reload service container", dockerFailure);
        }
    }

    private Network requireManagedNetwork(String networkName) {
        return findNetworkByName(networkName)
                .filter(network -> isManaged(network.getLabels()))
                .orElseThrow(() -> new WorkspaceContainerRuntimeException("Network not found"));
    }

    private List<String> connectedNetworkNamesOf(String containerId) {
        try {
            InspectContainerResponse inspectContainerResponse = dockerClient.inspectContainerCmd(containerId).exec();
            if (inspectContainerResponse.getNetworkSettings() == null
                    || inspectContainerResponse.getNetworkSettings().getNetworks() == null) {
                return List.of();
            }
            return List.copyOf(inspectContainerResponse.getNetworkSettings().getNetworks().keySet());
        } catch (NotFoundException notFoundException) {
            return List.of();
        } catch (DockerException dockerFailure) {
            throw failure("inspect container networks", dockerFailure);
        }
    }

    private static ManagedNetworkSummary summaryOf(Network network) {
        Map<String, String> labels = network.getLabels() == null ? Map.of() : network.getLabels();
        List<String> subnets = network.getIpam() == null || network.getIpam().getConfig() == null
                ? List.of()
                : network.getIpam().getConfig().stream()
                        .map(Network.Ipam.Config::getSubnet)
                        .filter(subnet -> subnet != null && subnet.contains("."))
                        .toList();
        return new ManagedNetworkSummary(network.getId(), network.getName(), labels.get(WorkspaceContainerLabels.ROLE),
                labels.get(WorkspaceContainerLabels.WORKSPACE_ID), companyIdOf(labels),
                Boolean.TRUE.equals(network.getInternal()), subnets);
    }

    /** The securedev.company label as a number; null if missing or not a number. */
    static Long companyIdOf(Map<String, String> labels) {
        String companyLabel = labels == null ? null : labels.get(WorkspaceContainerLabels.COMPANY);
        if (companyLabel == null || !companyLabel.matches("^[1-9][0-9]{0,18}$")) {
            return null;
        }
        return Long.valueOf(companyLabel);
    }

    private WorkspaceContainerSummary requireManagedContainer(String containerId) {
        return findContainer(containerId)
                .orElseThrow(() -> new WorkspaceContainerRuntimeException("Workspace container not found"));
    }

    /** Created by SecureDev AND by this installation (or, if adopted, by one from before instance labels). */
    private boolean isManaged(Map<String, String> labels) {
        if (labels == null
                || !WorkspaceContainerLabels.MANAGED_BY_VALUE.equals(labels.get(WorkspaceContainerLabels.MANAGED_BY))) {
            return false;
        }
        String instanceId = labels.get(WorkspaceContainerLabels.INSTANCE);
        return instanceId == null
                ? runtimeInstanceProperties.adoptUnlabelled()
                : instanceId.equals(runtimeInstanceProperties.id());
    }

    /** managed-by + this installation's id on every object SecureDev creates. */
    private Map<String, String> withInstanceLabel(Map<String, String> labels) {
        Map<String, String> labelsWithInstance = new HashMap<>(labels);
        labelsWithInstance.put(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE);
        labelsWithInstance.put(WorkspaceContainerLabels.INSTANCE, runtimeInstanceProperties.id());
        return labelsWithInstance;
    }

    private static Instant parseInstant(String dockerTimestamp) {
        try {
            return dockerTimestamp == null ? null : Instant.parse(dockerTimestamp);
        } catch (RuntimeException unparseable) {
            return null;
        }
    }

    /** Logs only what failed and the exception class: Docker's message may contain host paths. */
    private boolean isPaused(String containerId) {
        try {
            return Boolean.TRUE.equals(dockerClient.inspectContainerCmd(containerId).exec().getState().getPaused());
        } catch (DockerException inspectFailure) {
            return false;
        }
    }

    private static WorkspaceContainerRuntimeException failure(String operation, RuntimeException dockerFailure) {
        LOGGER.warn("Docker call failed: {} ({})", operation, dockerFailure.getClass().getSimpleName());
        return new WorkspaceContainerRuntimeException("Docker call failed: " + operation);
    }

    @Override
    public int removeDanglingImages(String labelFilter) {
        int removed = 0;
        for (com.github.dockerjava.api.model.Image image : dockerClient.listImagesCmd().withDanglingFilter(true)
                .withLabelFilter(labelFilter).exec()) {
            try {
                dockerClient.removeImageCmd(image.getId()).withForce(false).exec();
                removed++;
            } catch (com.github.dockerjava.api.exception.ConflictException | NotFoundException inUseOrGone) {
                // still used by a (stopped) container, or removed meanwhile
            }
        }
        return removed;
    }
}
