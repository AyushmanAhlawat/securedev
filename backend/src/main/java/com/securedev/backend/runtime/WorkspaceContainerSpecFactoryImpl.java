package com.securedev.backend.runtime;

import com.securedev.backend.company.CompanyFolders;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
public class WorkspaceContainerSpecFactoryImpl implements WorkspaceContainerSpecFactory {

    static final String CONTAINER_NAME_PREFIX = "securedev-";
    static final String CONTAINER_USER = "1000:1000";
    static final String WORKSPACE_CONTAINER_PATH = "/workspace";
    static final String TOOLCHAIN_STORE_CONTAINER_PATH = "/opt/securedev/toolchains";
    static final String HOME_CONTAINER_PATH = "/home/dev";
    static final String CACHE_CONTAINER_PATH = HOME_CONTAINER_PATH + "/.cache";
    static final String NETWORK_MODE_NONE = "none";
    /** A workspace's own network: only that container and the package gateway ("packages") are on it. */
    static final String WORKSPACE_NETWORK_PREFIX = "securedev-";
    /** Feature I2: every package manager talks to the gateway only (plain HTTP inside the workspace network). */
    static final String PACKAGE_GATEWAY_NPM_REGISTRY = "http://packages/npm/";
    /** T-G1: Maven Central through the gateway (the store's Maven has it in its settings; the wrapper reads this). */
    static final String PACKAGE_GATEWAY_MAVEN_REPOSITORY = "http://packages/maven2";
    /** Installer only: mise must download toolchains. */
    static final String NETWORK_MODE_BRIDGE = "bridge";
    static final String INSTALLER_STORE_CONTAINER_PATH = "/store";
    /** J1.8: the installer's restricted network ("securedev-installer-egress-&lt;instance id&gt;", made by the package module). */
    private static final Pattern INSTALLER_EGRESS_NETWORK_PATTERN = Pattern.compile("^securedev-installer-egress-[a-z0-9][a-z0-9-]{0,62}$");
    private static final Pattern EXTRA_HOST_PATTERN =
            Pattern.compile("^[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?:(25[0-5]|2[0-4][0-9]|1?[0-9]{1,2})(\\.(25[0-5]|2[0-4][0-9]|1?[0-9]{1,2})){3}$");
    /** T-G1: the locked install's config folder inside the staging folder (written by the backend). */
    static final String INSTALLER_LOCK_CONTAINER_PATH = INSTALLER_STORE_CONTAINER_PATH + "/.lock";
    static final String DROP_ALL_CAPABILITIES = "ALL";
    static final String NO_NEW_PRIVILEGES = "no-new-privileges:true";

    private static final String SYSTEM_PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin";
    private static final long TMP_SIZE_BYTES = 256L * 1024 * 1024;
    private static final long HOME_SIZE_BYTES = 64L * 1024 * 1024;
    private static final String GIT_ENTRY_NAME = ".git";

    /** Same rule as the workspace module: can never contain "/", "..", or a drive letter. */
    private static final Pattern WORKSPACE_ID_PATTERN = Pattern.compile("^ws-[A-Za-z0-9-]{1,36}$");
    private static final Pattern TOOLCHAIN_BIN_DIRECTORY_PATTERN =
            Pattern.compile("^" + TOOLCHAIN_STORE_CONTAINER_PATH + "(/[A-Za-z0-9._+-]+)+$");
    /** "install"/"latest" then tool@version arguments only: no flags, no URLs, no plugin/backend syntax. */
    private static final List<String> ALLOWED_MISE_SUBCOMMANDS = List.of("install", "latest");
    private static final Pattern MISE_TOOL_ARGUMENT_PATTERN = Pattern.compile("^[a-z]{1,16}(@[A-Za-z0-9.]{1,32})?$");
    /** mise must never look for or install updates of itself (decision: no calls home). */
    private static final List<String> MISE_QUIET_ENVIRONMENT = List.of(
            "MISE_DISABLE_UPDATE_WARNING=1",
            "MISE_AUTO_UPDATE=false",
            "MISE_YES=1");
    private static final long INFRASTRUCTURE_TMP_SIZE_BYTES = 64L * 1024 * 1024;
    private static final Pattern INFRASTRUCTURE_ROLE_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,30}$");
    /** name[:tag][@sha256:digest]: no spaces, no options. */
    private static final Pattern IMAGE_NAME_PATTERN =
            Pattern.compile("^[a-z0-9][a-z0-9._/-]{0,127}(:[A-Za-z0-9._-]{1,128})?(@sha256:[a-f0-9]{64})?$");
    /** uid or uid:gid, never 0 (root). */
    private static final Pattern NON_ROOT_USER_PATTERN = Pattern.compile("^[1-9][0-9]{0,9}(:[0-9]{1,10})?$");
    private static final Pattern NETWORK_NAME_PATTERN = Pattern.compile("^securedev-[a-z0-9-]{1,60}$");
    private static final Pattern NETWORK_ALIAS_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{0,30}$");
    private static final Pattern ENVIRONMENT_ENTRY_PATTERN = Pattern.compile("^[A-Z][A-Z0-9_]{0,63}=[A-Za-z0-9._:/^-]{0,128}$");
    private static final Pattern CONTAINER_PATH_PATTERN = Pattern.compile("^(/[A-Za-z0-9._-]+)+$");
    /** A non-root web server may bind port 80; nothing else. */
    private static final Map<String, Pattern> ALLOWED_SYSCTLS =
            Map.of("net.ipv4.ip_unprivileged_port_start", Pattern.compile("^(0|[1-9][0-9]{0,2}|10[0-1][0-9]|102[0-4])$"));
    private static final Pattern PROJECT_ENV_NAME_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,63}$");
    private static final int MAX_PROJECT_ENV_VALUE_LENGTH = 4096;
    /** Feature I4: the preview gateway publishes one port, on loopback only. */
    private static final int MAX_PUBLISHED_PORTS = 1;
    static final String DEV_SERVER_HOST_NAME = "HOST";
    static final String DEV_SERVER_HOST_VALUE = "0.0.0.0";
    private static final List<String> DOCKER_SOCKET_PATHS = List.of("/var/run/docker.sock", "/run/docker.sock");

    private final WorkspaceRuntimeProperties workspaceRuntimeProperties;
    private final Path workspaceRootDirectory;
    private final Path workspaceCacheRootDirectory;
    private final Path toolchainStoreRootDirectory;
    private final List<Path> forbiddenMountPaths;
    private final CompanyFolders companyFolders;

    public WorkspaceContainerSpecFactoryImpl(WorkspaceRuntimeProperties workspaceRuntimeProperties,
                                             CompanyFolders companyFolders) {
        this.workspaceRuntimeProperties = workspaceRuntimeProperties;
        this.companyFolders = companyFolders;
        this.workspaceRootDirectory = toAbsolutePath(workspaceRuntimeProperties.workspaceRootDirectory());
        this.workspaceCacheRootDirectory = toAbsolutePath(workspaceRuntimeProperties.workspaceCacheRootDirectory());
        this.toolchainStoreRootDirectory = toAbsolutePath(workspaceRuntimeProperties.toolchainStoreRootDirectory());
        this.forbiddenMountPaths = forbiddenMountPathsOf(workspaceRuntimeProperties);
    }

    @Override
    public WorkspaceContainerSpec createWorkspaceContainerSpec(WorkspaceContainerRequest workspaceContainerRequest) {
        String workspaceId = requireValidWorkspaceId(workspaceContainerRequest.workspaceId());
        Long companyId = workspaceContainerRequest.companyId();
        if (companyId == null || companyId <= 0) {
            throw new WorkspaceContainerSpecRefusedException("A workspace container belongs to a company");
        }
        // Feature O1: only this company's folders (data/<companyId>/workspaces and …/workspace-caches).
        Path companyWorkspaceRoot = companyFolders.folderOf(companyId, CompanyFolders.WORKSPACES);
        Path companyCacheRoot = companyFolders.folderOf(companyId, CompanyFolders.WORKSPACE_CACHES);
        Path workspaceHostPath = requireWorkspaceDirectory(workspaceContainerRequest.workspaceDirectoryPath(),
                companyWorkspaceRoot);
        Path toolchainStoreHostPath = requireDirectoryInsideRoot(
                workspaceContainerRequest.toolchainStoreDirectoryPath(), toolchainStoreRootDirectory, "toolchain store");
        Path cacheHostPath = requireDirectoryInsideRoot(
                companyCacheRoot.resolve(workspaceId), companyCacheRoot, "workspace cache");
        List<WorkspaceContainerMount> mounts = List.of(
                new WorkspaceContainerMount(workspaceHostPath, WORKSPACE_CONTAINER_PATH, false),
                new WorkspaceContainerMount(toolchainStoreHostPath, TOOLCHAIN_STORE_CONTAINER_PATH, true),
                new WorkspaceContainerMount(cacheHostPath, CACHE_CONTAINER_PATH, false));
        mounts.forEach(mount -> requireNoForbiddenPathIn(mount.hostPath()));

        return new WorkspaceContainerSpec(
                CONTAINER_NAME_PREFIX + workspaceId,
                imageNameOf(workspaceContainerRequest.workspaceContainerImage()),
                workspaceId,
                CONTAINER_USER,
                WORKSPACE_CONTAINER_PATH,
                List.of("sleep", "infinity"),
                withProjectEnvironment(environmentOf(workspaceContainerRequest.toolchainBinDirectories()),
                        workspaceContainerRequest.projectEnvironment()),
                Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                        WorkspaceContainerLabels.KIND, WorkspaceContainerLabels.KIND_WORKSPACE,
                        WorkspaceContainerLabels.WORKSPACE_ID, workspaceId,
                        WorkspaceContainerLabels.COMPANY, String.valueOf(companyId)),
                mounts,
                tmpfsMounts(),
                networkModeOf(workspaceId, workspaceContainerRequest.networkName()),
                true,
                List.of(DROP_ALL_CAPABILITIES),
                List.of(NO_NEW_PRIVILEGES),
                Math.round(workspaceRuntimeProperties.cpuLimit() * 1_000_000_000L),
                workspaceRuntimeProperties.memoryBytes(),
                workspaceRuntimeProperties.memoryBytes(),
                workspaceRuntimeProperties.pidsLimit());
    }

    /** Only the workspace's OWN network, never egress, the proxies' backend or another workspace's network. */
    private static String networkModeOf(String workspaceId, String networkName) {
        if (networkName == null) {
            return NETWORK_MODE_NONE;
        }
        if (!networkName.equals(WORKSPACE_NETWORK_PREFIX + workspaceId)) {
            throw new WorkspaceContainerSpecRefusedException("A workspace may only join its own network");
        }
        return networkName;
    }

    @Override
    public WorkspaceContainerSpec createInstallerContainerSpec(InstallerContainerRequest installerContainerRequest) {
        List<String> miseCommand = miseCommandOf(installerContainerRequest.miseArguments());
        List<WorkspaceContainerMount> mounts = new ArrayList<>();
        String miseDataDirectory = "/tmp/mise-data";
        if (installerContainerRequest.storeDirectoryPath() != null) {
            Path storeHostPath = requireDirectoryInsideRoot(installerContainerRequest.storeDirectoryPath(),
                    toolchainStoreRootDirectory, "toolchain staging");
            requireNoForbiddenPathIn(storeHostPath);
            mounts.add(new WorkspaceContainerMount(storeHostPath, INSTALLER_STORE_CONTAINER_PATH, false));
            miseDataDirectory = INSTALLER_STORE_CONTAINER_PATH;
        }
        boolean locked = installerContainerRequest.lockedInstall();
        if (locked && installerContainerRequest.storeDirectoryPath() == null) {
            throw new WorkspaceContainerSpecRefusedException("A locked install needs its staging folder");
        }
        List<String> environment = new ArrayList<>(installerEnvironmentOf(miseDataDirectory));
        if (locked) {
            environment.add("MISE_LOCKED=1");
            environment.add("MISE_TRUSTED_CONFIG_PATHS=" + INSTALLER_LOCK_CONTAINER_PATH);
        }
        // J1.8: the restricted installer network (only the allowed hosts, through the gateway), else Docker's bridge.
        String networkMode = NETWORK_MODE_BRIDGE;
        if (installerContainerRequest.egressNetwork() != null) {
            networkMode = requireMatch(installerContainerRequest.egressNetwork(), INSTALLER_EGRESS_NETWORK_PATTERN,
                    "Invalid installer network");
        }
        for (String extraHost : installerContainerRequest.extraHosts()) {
            requireMatch(extraHost, EXTRA_HOST_PATTERN, "Invalid installer host entry");
        }
        return new WorkspaceContainerSpec(
                CONTAINER_NAME_PREFIX + "installer-" + UUID.randomUUID().toString().substring(0, 8),
                installerContainerRequest.imageName(),
                null,
                CONTAINER_USER,
                // empty: mise finds no project config here or above (locked: only the lock folder's own config)
                locked ? INSTALLER_LOCK_CONTAINER_PATH : "/tmp",
                miseCommand,
                List.copyOf(environment),
                Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                        WorkspaceContainerLabels.KIND, WorkspaceContainerLabels.KIND_TOOLCHAIN_INSTALLER),
                mounts,
                tmpfsMounts(),
                networkMode,
                true,
                List.of(DROP_ALL_CAPABILITIES),
                List.of(NO_NEW_PRIVILEGES),
                Math.round(workspaceRuntimeProperties.cpuLimit() * 1_000_000_000L),
                workspaceRuntimeProperties.memoryBytes(),
                workspaceRuntimeProperties.memoryBytes(),
                workspaceRuntimeProperties.pidsLimit(),
                installerContainerRequest.extraHosts());
    }

    @Override
    public WorkspaceContainerSpec createProbeContainerSpec(String imageName, String containerUser, Path rootDirectory,
                                                           Path probeDirectory, List<String> command) {
        requireMatch(imageName, IMAGE_NAME_PATTERN, "Invalid image");
        requireMatch(containerUser, NON_ROOT_USER_PATTERN, "Invalid container user");
        Path probeHostPath = requireDirectoryInsideRoot(probeDirectory, rootDirectory.toAbsolutePath().normalize(),
                "probe folder");
        requireNoForbiddenPathIn(probeHostPath);
        if (command == null || command.isEmpty()) {
            throw new WorkspaceContainerSpecRefusedException("Invalid probe command");
        }
        return new WorkspaceContainerSpec(
                CONTAINER_NAME_PREFIX + "probe-" + UUID.randomUUID().toString().substring(0, 8),
                imageName,
                null,
                containerUser,
                WORKSPACE_CONTAINER_PATH,
                List.copyOf(command),
                List.of("HOME=/tmp", "LANG=C.UTF-8", "PATH=" + SYSTEM_PATH),
                Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                        WorkspaceContainerLabels.KIND, WorkspaceContainerLabels.KIND_STARTUP_PROBE),
                List.of(new WorkspaceContainerMount(probeHostPath, WORKSPACE_CONTAINER_PATH, false)),
                tmpfsMounts(),
                NETWORK_MODE_NONE,
                true,
                List.of(DROP_ALL_CAPABILITIES),
                List.of(NO_NEW_PRIVILEGES),
                500_000_000L,
                128L * 1024 * 1024,
                128L * 1024 * 1024,
                64);
    }

    @Override
    public InfrastructureContainerSpec createInfrastructureContainerSpec(
            InfrastructureContainerRequest infrastructureContainerRequest) {
        String role = requireMatch(infrastructureContainerRequest.role(), INFRASTRUCTURE_ROLE_PATTERN, "Invalid role");
        String imageName = requireMatch(infrastructureContainerRequest.imageName(), IMAGE_NAME_PATTERN, "Invalid image");
        String containerUser = requireMatch(infrastructureContainerRequest.containerUser(), NON_ROOT_USER_PATTERN,
                "Service containers never run as root");
        String networkName = requireMatch(infrastructureContainerRequest.networkName(), NETWORK_NAME_PATTERN,
                "Invalid network");
        infrastructureContainerRequest.networkAliases()
                .forEach(alias -> requireMatch(alias, NETWORK_ALIAS_PATTERN, "Invalid network alias"));
        infrastructureContainerRequest.environment()
                .forEach(variable -> requireMatch(variable, ENVIRONMENT_ENTRY_PATTERN, "Invalid environment variable"));
        infrastructureContainerRequest.sysctls().forEach((sysctlName, sysctlValue) -> {
            if (!ALLOWED_SYSCTLS.containsKey(sysctlName) || !ALLOWED_SYSCTLS.get(sysctlName).matcher(sysctlValue).matches()) {
                throw new WorkspaceContainerSpecRefusedException("Sysctl not allowed");
            }
        });
        String storageContainerPath = requireMatch(infrastructureContainerRequest.storageContainerPath(),
                CONTAINER_PATH_PATTERN, "Invalid storage path");
        if (infrastructureContainerRequest.storageRootDirectory() == null) {
            throw new WorkspaceContainerSpecRefusedException("The service storage folder is outside its root");
        }
        Path storageRootDirectory = infrastructureContainerRequest.storageRootDirectory().toAbsolutePath().normalize();
        Path storageHostPath = requireDirectoryInsideRoot(infrastructureContainerRequest.storageDirectoryPath(),
                storageRootDirectory, "service storage");
        requireNoForbiddenPathIn(storageHostPath);
        for (Path appDataRoot : List.of(workspaceRootDirectory, workspaceCacheRootDirectory, toolchainStoreRootDirectory,
                companyFolders.dataRootDirectory())) {
            Path appDataRealRoot = realPathIfExists(appDataRoot);
            if (storageHostPath.startsWith(appDataRealRoot) || appDataRealRoot.startsWith(storageHostPath)) {
                throw new WorkspaceContainerSpecRefusedException("A forbidden folder would be mounted");
            }
        }
        if (infrastructureContainerRequest.loopbackPublishedPorts().size() > MAX_PUBLISHED_PORTS
                || infrastructureContainerRequest.loopbackPublishedPorts().stream()
                        .anyMatch(port -> port == null || port < 1 || port > 65535)) {
            throw new WorkspaceContainerSpecRefusedException("Invalid published port");
        }
        if (infrastructureContainerRequest.cpuLimit() <= 0 || infrastructureContainerRequest.memoryBytes() <= 0
                || infrastructureContainerRequest.pidsLimit() <= 0) {
            throw new WorkspaceContainerSpecRefusedException("Service containers need CPU, memory and process limits");
        }
        return new InfrastructureContainerSpec(
                CONTAINER_NAME_PREFIX + role,
                imageName,
                role,
                containerUser,
                infrastructureContainerRequest.environment(),
                Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                        WorkspaceContainerLabels.KIND, WorkspaceContainerLabels.KIND_INFRASTRUCTURE,
                        WorkspaceContainerLabels.ROLE, role),
                List.of(new WorkspaceContainerMount(storageHostPath, storageContainerPath,
                        infrastructureContainerRequest.storageReadOnly())),
                Map.of("/tmp", "rw,nosuid,nodev,noexec,size=" + INFRASTRUCTURE_TMP_SIZE_BYTES),
                networkName,
                infrastructureContainerRequest.networkAliases(),
                List.of(DROP_ALL_CAPABILITIES),
                List.of(NO_NEW_PRIVILEGES),
                infrastructureContainerRequest.sysctls(),
                Math.round(infrastructureContainerRequest.cpuLimit() * 1_000_000_000L),
                infrastructureContainerRequest.memoryBytes(),
                infrastructureContainerRequest.memoryBytes(),
                infrastructureContainerRequest.pidsLimit(),
                infrastructureContainerRequest.loopbackPublishedPorts());
    }

    private static String requireMatch(String value, Pattern pattern, String refusal) {
        if (value == null || !pattern.matcher(value).matches()) {
            throw new WorkspaceContainerSpecRefusedException(refusal);
        }
        return value;
    }

    private static List<String> miseCommandOf(List<String> miseArguments) {
        if (miseArguments.size() < 2 || !ALLOWED_MISE_SUBCOMMANDS.contains(miseArguments.getFirst())) {
            throw new WorkspaceContainerSpecRefusedException("Invalid installer command");
        }
        for (String toolArgument : miseArguments.subList(1, miseArguments.size())) {
            if (toolArgument == null || !MISE_TOOL_ARGUMENT_PATTERN.matcher(toolArgument).matches()) {
                throw new WorkspaceContainerSpecRefusedException("Invalid installer command");
            }
        }
        List<String> miseCommand = new ArrayList<>();
        miseCommand.add("mise");
        miseCommand.addAll(miseArguments);
        return miseCommand;
    }

    /**
     * Config and state live in the throwaway /tmp, so no config file is ever read from anywhere else.
     * rustup's homes and its temp folder go into the data folder: Docker's tmpfs is noexec, and rustup-init
     * must run from its temp folder.
     */
    private static List<String> installerEnvironmentOf(String miseDataDirectory) {
        List<String> environment = new ArrayList<>(List.of(
                "HOME=" + HOME_CONTAINER_PATH,
                "LANG=C.UTF-8",
                "PATH=" + SYSTEM_PATH,
                "MISE_DATA_DIR=" + miseDataDirectory,
                "MISE_CACHE_DIR=" + miseDataDirectory + "/.cache",
                "MISE_CONFIG_DIR=/tmp/mise-config",
                "MISE_STATE_DIR=/tmp/mise-state",
                "MISE_GLOBAL_CONFIG_FILE=/tmp/mise-config/config.toml",
                "RUSTUP_HOME=" + miseDataDirectory + "/rustup",
                "CARGO_HOME=" + miseDataDirectory + "/cargo",
                "TMPDIR=" + miseDataDirectory + "/.tmp"));
        environment.addAll(MISE_QUIET_ENVIRONMENT);
        return environment;
    }

    private String imageNameOf(WorkspaceContainerImage workspaceContainerImage) {
        return workspaceContainerImage == WorkspaceContainerImage.TAURI
                ? workspaceRuntimeProperties.tauriImage()
                : workspaceRuntimeProperties.baseImage();
    }

    private static List<String> environmentOf(List<String> toolchainBinDirectories) {
        List<String> pathEntries = new ArrayList<>();
        for (String toolchainBinDirectory : toolchainBinDirectories) {
            pathEntries.add(requireToolchainBinDirectory(toolchainBinDirectory));
        }
        pathEntries.add(SYSTEM_PATH);
        List<String> environment = new ArrayList<>(List.of(
                "HOME=" + HOME_CONTAINER_PATH,
                "USER=dev",
                "SHELL=/bin/bash",
                "TERM=xterm-256color",
                "LANG=C.UTF-8",
                "XDG_CACHE_HOME=" + CACHE_CONTAINER_PATH,
                "npm_config_cache=" + CACHE_CONTAINER_PATH + "/npm",
                // npm, pnpm, yarn 1 and corepack: the package gateway only; no update checks, funding or audit calls.
                "npm_config_registry=" + PACKAGE_GATEWAY_NPM_REGISTRY,
                "npm_config_update_notifier=false",
                "npm_config_fund=false",
                "npm_config_audit=false",
                "npm_config_store_dir=" + CACHE_CONTAINER_PATH + "/pnpm-store",
                // Anything but the gateway is unreachable: fail within seconds instead of retrying for minutes.
                // pnpm reads the same npm_config_fetch_* settings.
                "npm_config_fetch_retries=1",
                "npm_config_fetch_retry_mintimeout=2000",
                "npm_config_fetch_retry_maxtimeout=5000",
                "yarn_registry=" + PACKAGE_GATEWAY_NPM_REGISTRY,
                "COREPACK_NPM_REGISTRY=" + PACKAGE_GATEWAY_NPM_REGISTRY,
                "NO_UPDATE_NOTIFIER=1",
                // yarn 2+ (berry): same registry; it refuses plain http unless the host is listed.
                "YARN_NPM_REGISTRY_SERVER=" + PACKAGE_GATEWAY_NPM_REGISTRY,
                "YARN_UNSAFE_HTTP_WHITELIST=packages",
                "YARN_ENABLE_TELEMETRY=0",
                "YARN_HTTP_RETRY=1",
                "PNPM_HOME=" + CACHE_CONTAINER_PATH + "/pnpm",
                "CARGO_HOME=" + CACHE_CONTAINER_PATH + "/cargo",
                // Build output stays in the private cache, never in the shared work tree.
                "CARGO_TARGET_DIR=" + CACHE_CONTAINER_PATH + "/cargo-target",
                // T-G1: ./mvnw fetches Maven itself from here (the gateway), never from the internet.
                "MVNW_REPOURL=" + PACKAGE_GATEWAY_MAVEN_REPOSITORY,
                "PATH=" + String.join(":", pathEntries),
                // mise is in the image only for the installer: here it must never fetch or install anything.
                "MISE_OFFLINE=1",
                "MISE_NOT_FOUND_AUTO_INSTALL=false"));
        environment.addAll(MISE_QUIET_ENVIRONMENT);
        javaHomeOf(toolchainBinDirectories).ifPresent(javaHome -> environment.add("JAVA_HOME=" + javaHome));
        return List.copyOf(environment);
    }

    /** T-G1: the confirmed JDK's folder (its bin folder's parent), if the project has one. */
    private static java.util.Optional<String> javaHomeOf(List<String> toolchainBinDirectories) {
        return toolchainBinDirectories.stream()
                .filter(binDirectory -> binDirectory.startsWith(TOOLCHAIN_STORE_CONTAINER_PATH + "/java/")
                        && binDirectory.endsWith("/bin"))
                .map(binDirectory -> binDirectory.substring(0, binDirectory.length() - "/bin".length()))
                .findFirst();
    }

    /**
     * Project dev values come AFTER SecureDev's and never replace one (a name SecureDev sets is skipped). Names and
     * values are checked again here (the runtime trusts no caller).
     */
    private static List<String> withProjectEnvironment(List<String> secureDevEnvironment,
                                                       Map<String, String> projectEnvironment) {
        java.util.Set<String> secureDevNames = new java.util.HashSet<>();
        secureDevEnvironment.forEach(variable -> secureDevNames.add(
                variable.substring(0, variable.indexOf('=')).toUpperCase(java.util.Locale.ROOT)));
        List<String> environment = new ArrayList<>(secureDevEnvironment);
        new java.util.TreeMap<>(projectEnvironment).forEach((name, value) -> {
            if (!PROJECT_ENV_NAME_PATTERN.matcher(name).matches() || value == null
                    || value.length() > MAX_PROJECT_ENV_VALUE_LENGTH || value.indexOf('\0') >= 0 || value.indexOf('\n') >= 0) {
                throw new WorkspaceContainerSpecRefusedException("Invalid project env value");
            }
            if (!secureDevNames.contains(name.toUpperCase(java.util.Locale.ROOT))) {
                environment.add(name + "=" + value);
            }
        });
        // Feature I4: dev servers that read HOST listen on all interfaces, so the preview gateway can reach them.
        // A default only: a project's own HOST value wins.
        if (!projectEnvironment.containsKey(DEV_SERVER_HOST_NAME)) {
            environment.add(DEV_SERVER_HOST_NAME + "=" + DEV_SERVER_HOST_VALUE);
        }
        return List.copyOf(environment);
    }

    private static Map<String, String> tmpfsMounts() {
        Map<String, String> tmpfsMounts = new LinkedHashMap<>();
        tmpfsMounts.put("/tmp", "rw,nosuid,nodev,size=" + TMP_SIZE_BYTES);
        tmpfsMounts.put(HOME_CONTAINER_PATH, "rw,nosuid,nodev,size=" + HOME_SIZE_BYTES + ",uid=1000,gid=1000,mode=0700");
        return tmpfsMounts;
    }

    private static String requireValidWorkspaceId(String workspaceId) {
        if (workspaceId == null || !WORKSPACE_ID_PATTERN.matcher(workspaceId).matches()) {
            throw new WorkspaceContainerSpecRefusedException("Invalid workspace id");
        }
        return workspaceId;
    }

    private static String requireToolchainBinDirectory(String toolchainBinDirectory) {
        if (toolchainBinDirectory == null || !TOOLCHAIN_BIN_DIRECTORY_PATTERN.matcher(toolchainBinDirectory).matches()
                || toolchainBinDirectory.contains("/../") || toolchainBinDirectory.endsWith("/..")
                || toolchainBinDirectory.contains("/./") || toolchainBinDirectory.endsWith("/.")) {
            throw new WorkspaceContainerSpecRefusedException("Invalid toolchain directory");
        }
        return toolchainBinDirectory;
    }

    /** The work tree must exist, be inside the workspace root, and hold no .git entry of any kind. */
    private Path requireWorkspaceDirectory(Path workspaceDirectoryPath, Path companyWorkspaceRoot) {
        if (workspaceDirectoryPath == null || !Files.isDirectory(workspaceDirectoryPath, LinkOption.NOFOLLOW_LINKS)) {
            throw new WorkspaceContainerSpecRefusedException("Workspace folder is missing");
        }
        Path workspaceRealPath = requireRealPathInsideRoot(workspaceDirectoryPath, companyWorkspaceRoot, "workspace");
        if (Files.exists(workspaceRealPath.resolve(GIT_ENTRY_NAME), LinkOption.NOFOLLOW_LINKS)) {
            throw new WorkspaceContainerSpecRefusedException("Workspace folder contains git data");
        }
        return workspaceRealPath;
    }

    /** Creates the folder if needed (only once it is known to be inside its root), then checks its real path. */
    private static Path requireDirectoryInsideRoot(Path directoryPath, Path rootDirectory, String mountName) {
        if (directoryPath == null || !isStrictlyInside(directoryPath.toAbsolutePath().normalize(), rootDirectory)) {
            throw new WorkspaceContainerSpecRefusedException("The " + mountName + " folder is outside its root");
        }
        try {
            Files.createDirectories(directoryPath);
        } catch (IOException ioException) {
            throw new WorkspaceContainerSpecRefusedException("The " + mountName + " folder could not be created");
        }
        return requireRealPathInsideRoot(directoryPath, rootDirectory, mountName);
    }

    /** Normalized AND real path (symlinks resolved) must be strictly inside the root's real path. */
    private static Path requireRealPathInsideRoot(Path path, Path rootDirectory, String mountName) {
        String refusal = "The " + mountName + " folder is outside its root";
        if (!isStrictlyInside(path.toAbsolutePath().normalize(), rootDirectory)) {
            throw new WorkspaceContainerSpecRefusedException(refusal);
        }
        try {
            Path realRootDirectory = rootDirectory.toRealPath();
            Path realPath = path.toRealPath();
            if (!isStrictlyInside(realPath, realRootDirectory)) {
                throw new WorkspaceContainerSpecRefusedException(refusal);
            }
            return realPath;
        } catch (IOException ioException) {
            throw new WorkspaceContainerSpecRefusedException(refusal);
        }
    }

    /** A mount may not be, contain, or sit inside a forbidden folder (git stores, mirrors, the Docker socket). */
    private void requireNoForbiddenPathIn(Path mountRealPath) {
        if (companyFolders.isInsideAnyGitFolder(mountRealPath)) {
            throw new WorkspaceContainerSpecRefusedException("A forbidden folder would be mounted");
        }
        for (Path forbiddenMountPath : forbiddenMountPaths) {
            Path forbiddenRealPath = realPathIfExists(forbiddenMountPath);
            if (mountRealPath.startsWith(forbiddenRealPath) || forbiddenRealPath.startsWith(mountRealPath)) {
                throw new WorkspaceContainerSpecRefusedException("A forbidden folder would be mounted");
            }
        }
    }

    private static boolean isStrictlyInside(Path path, Path rootDirectory) {
        return !path.equals(rootDirectory) && path.startsWith(rootDirectory);
    }

    private static Path realPathIfExists(Path path) {
        try {
            return Files.exists(path) ? path.toRealPath() : path;
        } catch (IOException ioException) {
            return path;
        }
    }

    private static List<Path> forbiddenMountPathsOf(WorkspaceRuntimeProperties workspaceRuntimeProperties) {
        List<Path> forbiddenMountPaths = new ArrayList<>();
        for (String forbiddenMountDirectory : workspaceRuntimeProperties.forbiddenMountDirectories()) {
            if (forbiddenMountDirectory != null && !forbiddenMountDirectory.isBlank()) {
                forbiddenMountPaths.add(toAbsolutePath(forbiddenMountDirectory));
            }
        }
        DOCKER_SOCKET_PATHS.forEach(dockerSocketPath -> forbiddenMountPaths.add(Paths.get(dockerSocketPath)));
        String dockerHost = workspaceRuntimeProperties.dockerHost();
        if (dockerHost != null && dockerHost.startsWith("unix://")) {
            forbiddenMountPaths.add(Paths.get(URI.create(dockerHost).getPath()));
        }
        return List.copyOf(forbiddenMountPaths);
    }

    private static Path toAbsolutePath(String directory) {
        return Paths.get(directory).toAbsolutePath().normalize();
    }
}
