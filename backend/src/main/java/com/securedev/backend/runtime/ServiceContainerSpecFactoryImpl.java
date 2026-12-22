package com.securedev.backend.runtime;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Component
public class ServiceContainerSpecFactoryImpl implements ServiceContainerSpecFactory {

    private static final Pattern WORKSPACE_ID = Pattern.compile("^ws-[A-Za-z0-9-]{1,36}$");
    private static final Pattern ALIAS = Pattern.compile("^[a-z][a-z0-9-]{0,30}$");
    /** Always by digest: exactly the approved image, never a moving tag. */
    private static final Pattern IMAGE_BY_DIGEST = Pattern.compile("^[a-z0-9][a-z0-9._/-]{0,127}@sha256:[a-f0-9]{64}$");
    private static final Pattern CONTAINER_ID = Pattern.compile("^[a-f0-9]{12,64}$");
    private static final Pattern NON_ROOT_USER = Pattern.compile("^([1-9][0-9]{0,9}):([1-9][0-9]{0,9})$");
    private static final Pattern ENV_NAME = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,63}$");
    private static final Pattern CONTAINER_PATH = Pattern.compile("^(/[A-Za-z0-9._-]+)+$");
    private static final Pattern COMMAND_ARGUMENT = Pattern.compile("^[A-Za-z0-9._=/:,-]{1,100}$");
    private static final Pattern FINGERPRINT = Pattern.compile("^[a-f0-9]{16,64}$");
    private static final List<String> FORBIDDEN_CONTAINER_PATHS = List.of("/", "/proc", "/sys", "/dev", "/etc",
            "/var/run/docker.sock", "/run/docker.sock");
    private static final int MAX_ENV_VALUE_LENGTH = 4096;
    private static final long TMPFS_SIZE_BYTES = 64L * 1024 * 1024;

    private final List<Path> forbiddenHostPaths;
    private final Path workspaceRootDirectory;

    public ServiceContainerSpecFactoryImpl(WorkspaceRuntimeProperties workspaceRuntimeProperties) {
        this.workspaceRootDirectory = Paths.get(workspaceRuntimeProperties.workspaceRootDirectory()).toAbsolutePath().normalize();
        List<Path> forbidden = new ArrayList<>();
        workspaceRuntimeProperties.forbiddenMountDirectories().forEach(directory ->
                forbidden.add(Paths.get(directory).toAbsolutePath().normalize()));
        forbidden.add(Paths.get(workspaceRuntimeProperties.toolchainStoreRootDirectory()).toAbsolutePath().normalize());
        forbidden.add(Paths.get(workspaceRuntimeProperties.workspaceCacheRootDirectory()).toAbsolutePath().normalize());
        forbidden.add(Paths.get("/var/run/docker.sock"));
        forbidden.add(Paths.get("/run/docker.sock"));
        this.forbiddenHostPaths = List.copyOf(forbidden);
    }

    @Override
    public ServiceContainerSpec createServiceContainerSpec(ServiceContainerRequest request) {
        String workspaceId = require(request.workspaceId(), WORKSPACE_ID, "Invalid workspace id");
        if (request.companyId() == null || request.companyId() <= 0) {
            throw new WorkspaceContainerSpecRefusedException("A service container belongs to a company");
        }
        String alias = require(request.alias(), ALIAS, "Invalid service alias");
        String imageReference = require(request.imageReference(), IMAGE_BY_DIGEST, "Service images are pinned by digest");
        String workspaceContainerId = require(request.workspaceContainerId(), CONTAINER_ID, "Invalid workspace container");
        java.util.regex.Matcher user = NON_ROOT_USER.matcher(request.containerUser() == null ? "" : request.containerUser());
        if (!user.matches()) {
            throw new WorkspaceContainerSpecRefusedException("Service containers never run as root");
        }
        String fingerprint = require(request.fingerprint(), FINGERPRINT, "Invalid fingerprint");
        request.command().forEach(argument -> require(argument, COMMAND_ARGUMENT, "Invalid service command"));
        List<String> environment = new ArrayList<>();
        request.environment().forEach((name, value) -> {
            if (!ENV_NAME.matcher(name).matches() || value == null || value.length() > MAX_ENV_VALUE_LENGTH
                    || value.indexOf('\0') >= 0 || value.indexOf('\n') >= 0) {
                throw new WorkspaceContainerSpecRefusedException("Invalid service env value");
            }
            environment.add(name + "=" + value);
        });

        String dataContainerPath = requireContainerPath(request.dataContainerPath());
        Path dataRootDirectory = request.dataRootDirectory().toAbsolutePath().normalize();
        Path dataHostPath = requireDataDirectory(request.dataDirectory(), dataRootDirectory);
        List<WorkspaceContainerMount> mounts = new ArrayList<>();
        mounts.add(new WorkspaceContainerMount(dataHostPath, dataContainerPath, false));
        if (request.initFile() != null) {
            String initDirectory = requireContainerPath(request.initDirectory());
            Path initHostPath = requireInitFile(request.initFile(), request.workspaceDirectory());
            mounts.add(new WorkspaceContainerMount(initHostPath,
                    initDirectory + "/" + initHostPath.getFileName().toString(), true));
        }
        Map<String, String> tmpfsMounts = new LinkedHashMap<>();
        for (String tmpfsPath : request.tmpfsPaths()) {
            tmpfsMounts.put(requireContainerPath(tmpfsPath), "rw,nosuid,nodev,noexec,size=" + TMPFS_SIZE_BYTES
                    + ",uid=" + user.group(1) + ",gid=" + user.group(2) + ",mode=0700");
        }
        if (request.cpuLimit() <= 0 || request.memoryBytes() <= 0 || request.pidsLimit() <= 0) {
            throw new WorkspaceContainerSpecRefusedException("Service containers need CPU, memory and process limits");
        }
        return new ServiceContainerSpec(
                "securedev-" + workspaceId + "-" + alias,
                imageReference,
                request.containerUser(),
                request.command(),
                environment,
                Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                        WorkspaceContainerLabels.KIND, WorkspaceContainerLabels.KIND_WORKSPACE_SERVICE,
                        WorkspaceContainerLabels.WORKSPACE_ID, workspaceId,
                        WorkspaceContainerLabels.COMPANY, String.valueOf(request.companyId()),
                        WorkspaceContainerLabels.SERVICE_ALIAS, alias,
                        WorkspaceContainerLabels.SERVICE_FINGERPRINT, fingerprint,
                        WorkspaceContainerLabels.SERVICE_NETWORK_CONTAINER, workspaceContainerId),
                mounts,
                tmpfsMounts,
                "container:" + workspaceContainerId,
                List.of("ALL"),
                List.of("no-new-privileges:true"),
                Math.round(request.cpuLimit() * 1_000_000_000L),
                request.memoryBytes(),
                request.memoryBytes(),
                request.pidsLimit());
    }

    private static String require(String value, Pattern pattern, String refusal) {
        if (value == null || !pattern.matcher(value).matches()) {
            throw new WorkspaceContainerSpecRefusedException(refusal);
        }
        return value;
    }

    private static String requireContainerPath(String containerPath) {
        String checked = require(containerPath, CONTAINER_PATH, "Invalid container path");
        if (FORBIDDEN_CONTAINER_PATHS.contains(checked) || checked.contains("/..") || checked.contains("/./")) {
            throw new WorkspaceContainerSpecRefusedException("Invalid container path");
        }
        return checked;
    }

    /** Created only once known to be strictly inside the root; real path checked; never overlaps app data. */
    private Path requireDataDirectory(Path dataDirectory, Path dataRootDirectory) {
        String refusal = "The service data folder is outside its root";
        if (dataDirectory == null || !isStrictlyInside(dataDirectory.toAbsolutePath().normalize(), dataRootDirectory)) {
            throw new WorkspaceContainerSpecRefusedException(refusal);
        }
        try {
            Files.createDirectories(dataDirectory);
            Path realRoot = dataRootDirectory.toRealPath();
            Path realData = dataDirectory.toRealPath();
            if (!isStrictlyInside(realData, realRoot)) {
                throw new WorkspaceContainerSpecRefusedException(refusal);
            }
            for (Path forbiddenPath : forbiddenHostPaths) {
                Path forbiddenRealPath = Files.exists(forbiddenPath) ? forbiddenPath.toRealPath() : forbiddenPath;
                if (realData.startsWith(forbiddenRealPath) || forbiddenRealPath.startsWith(realData)) {
                    throw new WorkspaceContainerSpecRefusedException("A forbidden folder would be mounted");
                }
            }
            Path realWorkspaceRoot = Files.exists(workspaceRootDirectory) ? workspaceRootDirectory.toRealPath() : workspaceRootDirectory;
            if (realData.startsWith(realWorkspaceRoot) || realWorkspaceRoot.startsWith(realData)) {
                throw new WorkspaceContainerSpecRefusedException("A forbidden folder would be mounted");
            }
            return realData;
        } catch (IOException ioException) {
            throw new WorkspaceContainerSpecRefusedException(refusal);
        }
    }

    /** A regular file (not a link) whose real path is strictly inside the workspace work tree. */
    private static Path requireInitFile(Path initFile, Path workspaceDirectory) {
        String refusal = "The init file must be a file inside the workspace";
        if (workspaceDirectory == null || !Files.isRegularFile(initFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new WorkspaceContainerSpecRefusedException(refusal);
        }
        try {
            Path realInit = initFile.toRealPath();
            if (!isStrictlyInside(realInit, workspaceDirectory.toRealPath())) {
                throw new WorkspaceContainerSpecRefusedException(refusal);
            }
            return realInit;
        } catch (IOException ioException) {
            throw new WorkspaceContainerSpecRefusedException(refusal);
        }
    }

    private static boolean isStrictlyInside(Path path, Path root) {
        return !path.equals(root) && path.startsWith(root);
    }
}
