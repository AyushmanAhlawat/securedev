package com.securedev.backend.runtime;

import com.securedev.backend.company.TestCompanies;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Feature I (I.3): the container lockdown flags and the host-path refusals. */
class WorkspaceContainerSpecFactoryImplTest {

    private static final String WORKSPACE_ID = "ws-test1234";

    @TempDir
    Path temporaryDirectory;

    private Path workspaceRoot;
    private Path toolchainStoreRoot;
    private Path gitStoreRoot;
    private WorkspaceContainerSpecFactory workspaceContainerSpecFactory;

    @BeforeEach
    void createRoots() throws IOException {
        Path realTemporaryDirectory = temporaryDirectory.toRealPath();
        workspaceRoot = Files.createDirectories(realTemporaryDirectory.resolve("workspaces"));
        toolchainStoreRoot = Files.createDirectories(realTemporaryDirectory.resolve("toolchain-store"));
        gitStoreRoot = Files.createDirectories(realTemporaryDirectory.resolve("git-workspace-stores"));
        Files.createDirectories(workspaceRoot.resolve(WORKSPACE_ID));
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                "unix:///var/run/docker.sock", "securedev-base:1", "securedev-base-tauri:1", 1.0,
                2_147_483_648L, 256, java.time.Duration.ofMinutes(30), 3,
                workspaceRoot.toString(), realTemporaryDirectory.resolve("workspace-caches").toString(),
                toolchainStoreRoot.toString(), List.of(gitStoreRoot.toString()));
        workspaceContainerSpecFactory = new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties,
                TestCompanies.runtimeFolders(workspaceRuntimeProperties));
    }

    private WorkspaceContainerRequest requestFor(Path workspaceDirectory, Path toolchainStoreDirectory,
                                                 List<String> toolchainBinDirectories) {
        return new WorkspaceContainerRequest(1L, WORKSPACE_ID, workspaceDirectory, WorkspaceContainerImage.BASE,
                toolchainStoreDirectory, toolchainBinDirectories);
    }

    private WorkspaceContainerRequest validRequest() {
        return requestFor(workspaceRoot.resolve(WORKSPACE_ID), toolchainStoreRoot.resolve("linux-arm64"), List.of());
    }

    /** Feature I4: HOST=0.0.0.0 so dev servers are reachable by the preview; a project's own HOST wins. */
    @Test
    void devServersListenOnAllInterfacesUnlessTheProjectSetsHost() {
        WorkspaceContainerSpec defaultSpec = workspaceContainerSpecFactory.createWorkspaceContainerSpec(validRequest());
        assertEquals(List.of("HOST=0.0.0.0"), defaultSpec.environment().stream()
                .filter(variable -> variable.startsWith("HOST=")).toList());

        WorkspaceContainerSpec projectSpec = workspaceContainerSpecFactory.createWorkspaceContainerSpec(
                new WorkspaceContainerRequest(1L, WORKSPACE_ID, workspaceRoot.resolve(WORKSPACE_ID), WorkspaceContainerImage.BASE,
                        toolchainStoreRoot.resolve("linux-arm64"), List.of(), null,
                        Map.of("HOST", "127.0.0.1", "MONGO_URI", "mongodb://localhost:27017/app")));
        assertEquals(List.of("HOST=127.0.0.1"), projectSpec.environment().stream()
                .filter(variable -> variable.startsWith("HOST=")).toList(), "the project's value, once");
        assertTrue(projectSpec.environment().contains("MONGO_URI=mongodb://localhost:27017/app"));
    }

    @Test
    void specIsLockedDown() {
        WorkspaceContainerSpec spec = workspaceContainerSpecFactory.createWorkspaceContainerSpec(validRequest());

        assertEquals("none", spec.networkMode());
        assertEquals("1000:1000", spec.containerUser());
        assertEquals(List.of("ALL"), spec.droppedCapabilities());
        assertEquals(List.of("no-new-privileges:true"), spec.securityOptions());
        assertTrue(spec.readOnlyRootFilesystem());
        assertEquals(Map.of("managed-by", "securedev", "securedev.kind", "workspace",
                "securedev.workspace-id", WORKSPACE_ID, "securedev.company", "1"), spec.labels());
        assertTrue(spec.environment().containsAll(List.of("MISE_OFFLINE=1", "MISE_DISABLE_UPDATE_WARNING=1",
                "MISE_AUTO_UPDATE=false", "npm_config_cache=/home/dev/.cache/npm", "PNPM_HOME=/home/dev/.cache/pnpm",
                "CARGO_HOME=/home/dev/.cache/cargo", "CARGO_TARGET_DIR=/home/dev/.cache/cargo-target")));
        assertEquals("securedev-base:1", spec.imageName(), "workspace containers never use the installer image");
        assertEquals("securedev-" + WORKSPACE_ID, spec.containerName());
        assertEquals("securedev-base:1", spec.imageName());
        assertEquals(1_000_000_000L, spec.nanoCpus());
        assertEquals(2_147_483_648L, spec.memoryBytes());
        assertEquals(spec.memoryBytes(), spec.memorySwapBytes(), "no swap");
        assertEquals(256, spec.pidsLimit());
        assertEquals(Set.of("/tmp", "/home/dev"), spec.tmpfsMounts().keySet());
        assertTrue(spec.tmpfsMounts().get("/home/dev").contains("uid=1000"));
    }

    @Test
    void onlyTheThreeExpectedMountsWithTheRightModes() {
        WorkspaceContainerSpec spec = workspaceContainerSpecFactory.createWorkspaceContainerSpec(validRequest());

        assertEquals(3, spec.mounts().size());
        assertMount(spec, "/workspace", false);
        assertMount(spec, "/opt/securedev/toolchains", true);
        assertMount(spec, "/home/dev/.cache", false);
        spec.mounts().forEach(mount -> {
            assertFalse(mount.hostPath().toString().contains("docker.sock"));
            assertFalse(mount.hostPath().startsWith(gitStoreRoot));
            assertFalse(mount.toString().contains(temporaryDirectory.getFileName().toString()), "toString has no host path");
        });
    }

    private static void assertMount(WorkspaceContainerSpec spec, String containerPath, boolean readOnly) {
        assertTrue(spec.mounts().stream().anyMatch(mount ->
                mount.containerPath().equals(containerPath) && mount.readOnly() == readOnly), containerPath);
    }

    @Test
    void toolchainBinDirectoriesGoFirstOnPathAndBadOnesAreRefused() {
        WorkspaceContainerSpec spec = workspaceContainerSpecFactory.createWorkspaceContainerSpec(requestFor(
                workspaceRoot.resolve(WORKSPACE_ID), toolchainStoreRoot.resolve("linux-arm64"),
                List.of("/opt/securedev/toolchains/installs/node/22.11.0/bin")));
        assertTrue(spec.environment().contains(
                "PATH=/opt/securedev/toolchains/installs/node/22.11.0/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"));

        for (String badBinDirectory : List.of("/usr/bin", "/opt/securedev/toolchains/../../etc",
                "/opt/securedev/toolchains/a;rm -rf /", "relative/bin")) {
            assertRefused(requestFor(workspaceRoot.resolve(WORKSPACE_ID), toolchainStoreRoot.resolve("linux-arm64"),
                    List.of(badBinDirectory)));
        }
    }

    @Test
    void hostPathsOutsideTheirRootsAreRefused() throws IOException {
        Path outsideDirectory = Files.createDirectories(temporaryDirectory.toRealPath().resolve("outside"));
        Path symlinkEscape = Files.createSymbolicLink(workspaceRoot.resolve("ws-escape123"), outsideDirectory);

        assertRefused(requestFor(outsideDirectory, toolchainStoreRoot.resolve("linux-arm64"), List.of()));
        assertRefused(requestFor(workspaceRoot, toolchainStoreRoot.resolve("linux-arm64"), List.of()));
        assertRefused(requestFor(symlinkEscape, toolchainStoreRoot.resolve("linux-arm64"), List.of()));
        assertRefused(requestFor(workspaceRoot.resolve("ws-missing1"), toolchainStoreRoot.resolve("linux-arm64"), List.of()));
        assertRefused(requestFor(workspaceRoot.resolve(WORKSPACE_ID), outsideDirectory, List.of()));
        assertRefused(requestFor(workspaceRoot.resolve(WORKSPACE_ID), toolchainStoreRoot, List.of()));
        assertRefused(requestFor(workspaceRoot.resolve(WORKSPACE_ID), toolchainStoreRoot.resolve("../outside"), List.of()));
    }

    @Test
    void gitDataAndForbiddenFoldersAreNeverMounted() throws IOException {
        Path workspaceDirectory = workspaceRoot.resolve(WORKSPACE_ID);
        Files.writeString(workspaceDirectory.resolve(".git"), "gitdir: somewhere\n");
        assertRefused(requestFor(workspaceDirectory, toolchainStoreRoot.resolve("linux-arm64"), List.of()));
        Files.delete(workspaceDirectory.resolve(".git"));

        // A workspace root that contains the git store root would expose every store.
        WorkspaceRuntimeProperties storeInsideWorkspaces = new WorkspaceRuntimeProperties(
                "unix:///var/run/docker.sock", "b", "t", 1.0, 1L, 1, null, 3,
                workspaceRoot.toString(), temporaryDirectory.toRealPath().resolve("caches").toString(),
                toolchainStoreRoot.toString(), List.of(workspaceDirectory.resolve("nested-store").toString()));
        WorkspaceContainerSpecFactory factoryWithStoreInsideWorkspaces = new WorkspaceContainerSpecFactoryImpl(
                storeInsideWorkspaces, TestCompanies.runtimeFolders(storeInsideWorkspaces));
        assertThrows(WorkspaceContainerSpecRefusedException.class,
                () -> factoryWithStoreInsideWorkspaces.createWorkspaceContainerSpec(validRequest()));
    }

    @Test
    void invalidWorkspaceIdsAreRefusedWithoutPathsInTheMessage() {
        for (String badWorkspaceId : List.of("../ws-x", "ws-a/b", "ws-", "workspace")) {
            WorkspaceContainerSpecRefusedException refused = assertThrows(WorkspaceContainerSpecRefusedException.class,
                    () -> workspaceContainerSpecFactory.createWorkspaceContainerSpec(new WorkspaceContainerRequest(1L, 
                            badWorkspaceId, workspaceRoot.resolve(WORKSPACE_ID), WorkspaceContainerImage.BASE,
                            toolchainStoreRoot.resolve("linux-arm64"), List.of())));
            assertFalse(refused.getMessage().contains("/"));
        }
    }

    @Test
    void tauriRequestUsesTheTauriImage() {
        WorkspaceContainerSpec spec = workspaceContainerSpecFactory.createWorkspaceContainerSpec(
                new WorkspaceContainerRequest(1L, WORKSPACE_ID, workspaceRoot.resolve(WORKSPACE_ID),
                        WorkspaceContainerImage.TAURI, toolchainStoreRoot.resolve("linux-arm64"), List.of()));
        assertEquals("securedev-base-tauri:1", spec.imageName());
    }

    @Test
    void aStartupProbeIsLockedDownAndMountsOnlyItsFolderInsideTheRoot() throws IOException {
        Path probeFolder = Files.createDirectories(workspaceRoot.resolve(".securedev-probe-1"));
        WorkspaceContainerSpec probe = workspaceContainerSpecFactory.createProbeContainerSpec("securedev-base:1", "1000:1000",
                workspaceRoot, probeFolder, List.of("sh", "-c", "true"));
        assertEquals("none", probe.networkMode());
        assertEquals(List.of("ALL"), probe.droppedCapabilities());
        assertTrue(probe.readOnlyRootFilesystem());
        assertEquals(1, probe.mounts().size());
        assertEquals("/workspace", probe.mounts().getFirst().containerPath());
        assertEquals("startup-probe", probe.labels().get("securedev.kind"));
        assertThrows(WorkspaceContainerSpecRefusedException.class, () -> workspaceContainerSpecFactory.createProbeContainerSpec(
                "securedev-base:1", "0:0", workspaceRoot, probeFolder, List.of("true")), "never root");
        assertThrows(WorkspaceContainerSpecRefusedException.class, () -> workspaceContainerSpecFactory.createProbeContainerSpec(
                "securedev-base:1", "1000:1000", workspaceRoot, workspaceRoot, List.of("true")), "strictly inside the root");
        assertThrows(WorkspaceContainerSpecRefusedException.class, () -> workspaceContainerSpecFactory.createProbeContainerSpec(
                "securedev-base:1", "1000:1000", workspaceRoot, gitStoreRoot, List.of("true")), "never git data");
    }

    @Test
    void theRestrictedInstallerUsesOnlyItsNetworkAndValidHostEntries() throws IOException {
        Path stagingDirectory = Files.createDirectories(toolchainStoreRoot.resolve(".staging-linux-arm64").resolve("run-3"));
        WorkspaceContainerSpec restricted = workspaceContainerSpecFactory.createInstallerContainerSpec(new InstallerContainerRequest(
                "securedev-base:1", List.of("install", "node@22.24.0"), stagingDirectory, false, "securedev-installer-egress-local",
                List.of("nodejs.org:10.210.4.2", "github.com:10.210.4.2")));
        assertEquals("securedev-installer-egress-local", restricted.networkMode());
        assertEquals(List.of("nodejs.org:10.210.4.2", "github.com:10.210.4.2"), restricted.extraHosts());
        assertEquals("bridge", workspaceContainerSpecFactory.createInstallerContainerSpec(new InstallerContainerRequest(
                "securedev-base:1", List.of("install", "node@22.24.0"), stagingDirectory)).networkMode());
        for (String network : List.of("bridge", "host", "securedev-egress", "securedev-ws-x", "securedev-installer-egress")) {
            assertThrows(WorkspaceContainerSpecRefusedException.class, () -> workspaceContainerSpecFactory.createInstallerContainerSpec(
                    new InstallerContainerRequest("securedev-base:1", List.of("install", "node@22.24.0"), stagingDirectory, false,
                            network, List.of())), network);
        }
        for (String entry : List.of("nodejs.org", "nodejs.org:host-gateway", "x y:10.0.0.1", "nodejs.org:999.1.1.1")) {
            assertThrows(WorkspaceContainerSpecRefusedException.class, () -> workspaceContainerSpecFactory.createInstallerContainerSpec(
                    new InstallerContainerRequest("securedev-base:1", List.of("install", "node@22.24.0"), stagingDirectory, false,
                            "securedev-installer-egress-local", List.of(entry))), entry);
        }
    }

    @Test
    void aLockedInstallRunsInItsLockFolderInMisesLockedMode() throws IOException {
        Path stagingDirectory = Files.createDirectories(toolchainStoreRoot.resolve(".staging-linux-arm64").resolve("run-2"));
        WorkspaceContainerSpec spec = workspaceContainerSpecFactory.createInstallerContainerSpec(
                new InstallerContainerRequest("securedev-base:1", List.of("install", "java"), stagingDirectory, true));
        assertEquals("/store/.lock", spec.workingDirectory());
        assertTrue(spec.environment().containsAll(List.of("MISE_LOCKED=1", "MISE_TRUSTED_CONFIG_PATHS=/store/.lock")));
        assertFalse(workspaceContainerSpecFactory.createInstallerContainerSpec(new InstallerContainerRequest(
                "securedev-base:1", List.of("install", "node@22.24.0"), stagingDirectory)).environment().contains("MISE_LOCKED=1"));
        assertThrows(WorkspaceContainerSpecRefusedException.class, () -> workspaceContainerSpecFactory
                .createInstallerContainerSpec(new InstallerContainerRequest("securedev-base:1", List.of("install", "java"), null, true)));
    }

    @Test
    void aConfirmedJdkSetsJavaHomeAndTheMavenWrapperUsesTheGateway() throws IOException {
        Path toolchainStore = Files.createDirectories(toolchainStoreRoot.resolve("linux-arm64"));
        List<String> environment = workspaceContainerSpecFactory.createWorkspaceContainerSpec(requestFor(
                workspaceRoot.resolve(WORKSPACE_ID), toolchainStore, List.of("/opt/securedev/toolchains/java/21.0.13/bin",
                        "/opt/securedev/toolchains/maven/3.9.16/bin"))).environment();
        assertTrue(environment.contains("JAVA_HOME=/opt/securedev/toolchains/java/21.0.13"), environment.toString());
        assertTrue(environment.contains("MVNW_REPOURL=http://packages/maven2"));
        assertTrue(workspaceContainerSpecFactory.createWorkspaceContainerSpec(requestFor(workspaceRoot.resolve(WORKSPACE_ID),
                toolchainStore, List.of())).environment().stream().noneMatch(entry -> entry.startsWith("JAVA_HOME=")));
    }

    @Test
    void installerHasNetworkButMountsOnlyItsStagingFolder() throws IOException {
        Path stagingDirectory = toolchainStoreRoot.resolve(".staging-linux-arm64").resolve("run-1");
        WorkspaceContainerSpec spec = workspaceContainerSpecFactory.createInstallerContainerSpec(
                new InstallerContainerRequest("securedev-base:1", List.of("install", "node@22.24.0"), stagingDirectory));

        assertEquals("bridge", spec.networkMode());
        assertEquals(List.of("mise", "install", "node@22.24.0"), spec.command());
        assertEquals("/tmp", spec.workingDirectory());
        assertEquals(1, spec.mounts().size(), "only the staging folder");
        assertEquals("/store", spec.mounts().getFirst().containerPath());
        assertFalse(spec.mounts().getFirst().readOnly());
        assertTrue(spec.mounts().getFirst().hostPath().startsWith(toolchainStoreRoot));
        assertNull(spec.workspaceId());
        assertEquals("toolchain-installer", spec.labels().get("securedev.kind"));
        assertFalse(spec.labels().containsKey("securedev.workspace-id"));
        assertEquals("1000:1000", spec.containerUser());
        assertEquals(List.of("ALL"), spec.droppedCapabilities());
        assertTrue(spec.readOnlyRootFilesystem());
        assertTrue(spec.environment().containsAll(List.of("MISE_DATA_DIR=/store", "MISE_DISABLE_UPDATE_WARNING=1",
                "MISE_AUTO_UPDATE=false", "MISE_GLOBAL_CONFIG_FILE=/tmp/mise-config/config.toml",
                "RUSTUP_HOME=/store/rustup", "CARGO_HOME=/store/cargo", "TMPDIR=/store/.tmp")));

        WorkspaceContainerSpec resolveSpec = workspaceContainerSpecFactory.createInstallerContainerSpec(
                new InstallerContainerRequest("securedev-base:1", List.of("latest", "node@22"), null));
        assertTrue(resolveSpec.mounts().isEmpty(), "resolving mounts nothing at all");
    }

    @Test
    void installerRefusesWorkspacesBadArgumentsAndForeignFolders() throws IOException {
        Path workspaceDirectory = workspaceRoot.resolve(WORKSPACE_ID);
        for (Path forbiddenStaging : List.of(workspaceDirectory, gitStoreRoot.resolve("x"), toolchainStoreRoot)) {
            assertThrows(WorkspaceContainerSpecRefusedException.class, () -> workspaceContainerSpecFactory
                    .createInstallerContainerSpec(new InstallerContainerRequest("securedev-base:1",
                            List.of("install", "node@22.24.0"), forbiddenStaging)));
        }
        for (List<String> badArguments : List.of(List.of("exec", "node@22"), List.of("install"),
                List.of("install", "asdf:node@22"), List.of("install", "node@22;rm -rf /"),
                List.of("install", "--yes", "node@22"), List.of("use", "node@22"),
                List.of("install", "node@https://example.com/x"))) {
            assertThrows(WorkspaceContainerSpecRefusedException.class, () -> workspaceContainerSpecFactory
                    .createInstallerContainerSpec(new InstallerContainerRequest("securedev-base:1", badArguments, null)));
        }
    }

    private void assertRefused(WorkspaceContainerRequest workspaceContainerRequest) {
        WorkspaceContainerSpecRefusedException refused = assertThrows(WorkspaceContainerSpecRefusedException.class,
                () -> workspaceContainerSpecFactory.createWorkspaceContainerSpec(workspaceContainerRequest));
        assertFalse(refused.getMessage().contains(temporaryDirectory.getFileName().toString()), "no host path in message");
    }

    // ---------- Feature I2: the workspace's own network ----------

    @Test
    void aWorkspaceJoinsOnlyItsOwnNetwork() throws IOException {
        Path workspaceDirectory = workspaceRoot.resolve(WORKSPACE_ID);
        Path toolchainStore = Files.createDirectories(toolchainStoreRoot.resolve("linux-arm64"));
        WorkspaceContainerSpec ownNetworkSpec = workspaceContainerSpecFactory.createWorkspaceContainerSpec(
                new WorkspaceContainerRequest(1L, WORKSPACE_ID, workspaceDirectory, WorkspaceContainerImage.BASE,
                        toolchainStore, List.of(), "securedev-" + WORKSPACE_ID));
        assertEquals("securedev-" + WORKSPACE_ID, ownNetworkSpec.networkMode());
        assertEquals("none", workspaceContainerSpecFactory.createWorkspaceContainerSpec(
                requestFor(workspaceDirectory, toolchainStore, List.of())).networkMode(), "no network = none");

        for (String foreignNetwork : List.of("securedev-egress", "securedev-packages-backend", "bridge", "host",
                "securedev-ws-other1234", "container:securedev-package-gateway")) {
            assertThrows(WorkspaceContainerSpecRefusedException.class, () -> workspaceContainerSpecFactory
                    .createWorkspaceContainerSpec(new WorkspaceContainerRequest(1L, WORKSPACE_ID, workspaceDirectory,
                            WorkspaceContainerImage.BASE, toolchainStore, List.of(), foreignNetwork)), foreignNetwork);
        }
    }

    // ---------- Feature I2: long-running service containers ----------

    private InfrastructureContainerRequest serviceRequest(String containerUser, Path storageRoot, Path storageFolder,
                                                          List<String> environment, Map<String, String> sysctls) {
        return new InfrastructureContainerRequest("package-gateway", "securedev-package-gateway:1", containerUser,
                environment, storageRoot, storageFolder, "/var/cache/securedev-gateway", "securedev-packages-backend",
                List.of("packages"), 1.0, 268_435_456L, 256, sysctls);
    }

    @Test
    void serviceContainerIsLockedDownWithOnlyItsStorageWritable() throws IOException {
        Path storageRoot = Files.createDirectories(temporaryDirectory.toRealPath().resolve("package-store"));

        InfrastructureContainerSpec serviceSpec = workspaceContainerSpecFactory.createInfrastructureContainerSpec(
                serviceRequest("101", storageRoot, storageRoot.resolve("gateway"), List.of("GATEWAY_REQUEST_BURST=400"),
                        Map.of("net.ipv4.ip_unprivileged_port_start", "0")));

        assertEquals("securedev-package-gateway", serviceSpec.containerName());
        assertEquals("101", serviceSpec.containerUser());
        assertEquals(List.of("ALL"), serviceSpec.droppedCapabilities());
        assertEquals(List.of("no-new-privileges:true"), serviceSpec.securityOptions());
        assertEquals(Map.of("managed-by", "securedev", "securedev.kind", "infrastructure",
                "securedev.role", "package-gateway"), serviceSpec.labels());
        assertEquals(1, serviceSpec.mounts().size());
        assertEquals(storageRoot.resolve("gateway"), serviceSpec.mounts().getFirst().hostPath());
        assertFalse(serviceSpec.mounts().getFirst().readOnly());
        assertTrue(serviceSpec.tmpfsMounts().get("/tmp").contains("noexec"));
        assertEquals(serviceSpec.memoryBytes(), serviceSpec.memorySwapBytes());
        assertFalse(serviceSpec.toString().contains(storageRoot.toString()), "no host path in toString");
    }

    @Test
    void serviceContainerRefusesRootBadFoldersVariablesAndSysctls() throws IOException {
        Path storageRoot = Files.createDirectories(temporaryDirectory.toRealPath().resolve("package-store"));
        Path storageFolder = storageRoot.resolve("gateway");
        List<InfrastructureContainerRequest> refusedRequests = List.of(
                serviceRequest("0", storageRoot, storageFolder, List.of(), Map.of()),
                serviceRequest("0:0", storageRoot, storageFolder, List.of(), Map.of()),
                serviceRequest("root", storageRoot, storageFolder, List.of(), Map.of()),
                serviceRequest("101", storageRoot, storageRoot, List.of(), Map.of()),
                serviceRequest("101", storageRoot, temporaryDirectory.resolve("elsewhere"), List.of(), Map.of()),
                serviceRequest("101", storageRoot, storageRoot.resolve("../workspaces/x"), List.of(), Map.of()),
                serviceRequest("101", workspaceRoot, workspaceRoot.resolve(WORKSPACE_ID), List.of(), Map.of()),
                serviceRequest("101", temporaryDirectory.toRealPath(), gitStoreRoot.resolve("x"), List.of(), Map.of()),
                serviceRequest("101", storageRoot, storageFolder, List.of("GATEWAY_X=$(id)"), Map.of()),
                serviceRequest("101", storageRoot, storageFolder, List.of("lower=1"), Map.of()),
                serviceRequest("101", storageRoot, storageFolder, List.of(), Map.of("kernel.shmmax", "1")),
                serviceRequest("101", storageRoot, storageFolder, List.of(),
                        Map.of("net.ipv4.ip_unprivileged_port_start", "-1")));
        for (InfrastructureContainerRequest refusedRequest : refusedRequests) {
            WorkspaceContainerSpecRefusedException refused = assertThrows(WorkspaceContainerSpecRefusedException.class,
                    () -> workspaceContainerSpecFactory.createInfrastructureContainerSpec(refusedRequest),
                    refusedRequest.containerUser() + " " + refusedRequest.environment() + " " + refusedRequest.sysctls());
            assertFalse(refused.getMessage().contains(temporaryDirectory.getFileName().toString()), "no host path");
        }
        // A symlink inside the root that points at the workspaces is refused too.
        Path linkToWorkspaces = Files.createSymbolicLink(storageRoot.resolve("link"), workspaceRoot);
        assertThrows(WorkspaceContainerSpecRefusedException.class, () -> workspaceContainerSpecFactory
                .createInfrastructureContainerSpec(serviceRequest("101", storageRoot, linkToWorkspaces.resolve("x"),
                        List.of(), Map.of())));
    }
}
