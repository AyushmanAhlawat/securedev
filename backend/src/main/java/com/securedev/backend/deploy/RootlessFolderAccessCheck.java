package com.securedev.backend.deploy;

import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.packages.PackageProxyProperties;
import com.securedev.backend.preview.PreviewProperties;
import com.securedev.backend.runtime.OneShotContainerResult;
import com.securedev.backend.toolchain.ToolchainProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * J1: under rootless Docker, container uids are the user's subordinate uids on the host, so files written by the
 * backend (host git, folder creation) and by containers (dev 1000, services 999, gateways 101 / 10001) must stay
 * usable by both. Each data folder gets POSIX ACLs (default ACLs for new files) for the mapped uids and the backend's
 * own user, then probes prove it: the container writes, the file is owned by the mapped uid, the backend writes it
 * back, and the container writes a file the backend created. Docker Desktop never needs this (development only).
 */
@Component
public class RootlessFolderAccessCheck implements StartupCheck {

    static final String NAME = "rootless-folder-access";
    static final String ACL_MARKER = ".securedev-acl";
    private static final Duration ACL_TIMEOUT = Duration.ofMinutes(10);

    private final DeploymentProperties deploymentProperties;
    private final StartupProbes startupProbes;
    private final HostCommandRunner hostCommandRunner;
    private final Map<Path, List<Long>> containerUidsByRoot;

    @org.springframework.beans.factory.annotation.Autowired
    public RootlessFolderAccessCheck(DeploymentProperties deploymentProperties, StartupProbes startupProbes,
                                     HostCommandRunner hostCommandRunner, CompanyFolders companyFolders,
                                     ToolchainProperties toolchainProperties, PackageProxyProperties packageProxyProperties,
                                     PreviewProperties previewProperties) {
        this(deploymentProperties, startupProbes, hostCommandRunner, rootsOf(companyFolders, toolchainProperties,
                packageProxyProperties, previewProperties));
    }

    /** @param containerUidsByRoot each data folder → the container uids that write in it */
    RootlessFolderAccessCheck(DeploymentProperties deploymentProperties, StartupProbes startupProbes,
                              HostCommandRunner hostCommandRunner, Map<Path, List<Long>> containerUidsByRoot) {
        this.deploymentProperties = deploymentProperties;
        this.startupProbes = startupProbes;
        this.hostCommandRunner = hostCommandRunner;
        this.containerUidsByRoot = containerUidsByRoot;
    }

    private static Map<Path, List<Long>> rootsOf(CompanyFolders companyFolders, ToolchainProperties toolchainProperties,
                                                 PackageProxyProperties packageProxyProperties,
                                                 PreviewProperties previewProperties) {
        Map<Path, List<Long>> roots = new LinkedHashMap<>();
        // Work trees, caches, git stores (host only) and service data (999).
        roots.put(companyFolders.dataRootDirectory(), List.of(1000L, 999L));
        roots.put(absolute(toolchainProperties.storeRootDirectory()), List.of(1000L));
        roots.put(absolute(packageProxyProperties.storageRootDirectory()), List.of(101L, 10001L));
        roots.put(absolute(previewProperties.gatewayStorageRootDirectory()), List.of(101L));
        return roots;
    }

    @Override
    public int order() {
        return 50;
    }

    @Override
    public List<Result> run() {
        long hostUid = new com.sun.security.auth.module.UnixSystem().getUid();
        Optional<RootlessUidMapping> mapping;
        try {
            mapping = RootlessUidMapping.parse(Files.readString(Path.of(deploymentProperties.subuidFile())),
                    System.getProperty("user.name"), hostUid);
        } catch (IOException unreadable) {
            mapping = Optional.empty();
        }
        if (mapping.isEmpty()) {
            return List.of(Result.fail(NAME, "no subordinate uids for this user in " + deploymentProperties.subuidFile()
                    + " (rootless Docker needs them)"));
        }
        List<Result> results = new ArrayList<>();
        for (Map.Entry<Path, List<Long>> root : containerUidsByRoot.entrySet()) {
            results.add(grantAccess(root.getKey(), root.getValue(), mapping.get()));
            for (long containerUid : root.getValue()) {
                results.add(probe(root.getKey(), containerUid, mapping.get()));
            }
        }
        return results;
    }

    /** setfacl on the whole folder once (marker), then on the folder itself at every start (cheap). */
    Result grantAccess(Path root, List<Long> containerUids, RootlessUidMapping mapping) {
        try {
            Files.createDirectories(root);
        } catch (IOException ioException) {
            return Result.fail(NAME, root.getFileName() + " could not be created");
        }
        List<Long> hostUids = new ArrayList<>(containerUids.stream().map(mapping::hostUidOf).toList());
        hostUids.add(mapping.hostUid());
        String access = hostUids.stream().map(uid -> "u:" + uid + ":rwX").collect(Collectors.joining(",")) + ",m::rwx";
        String defaults = hostUids.stream().map(uid -> "d:u:" + uid + ":rwX").collect(Collectors.joining(",")) + ",d:m::rwx";
        Path marker = root.resolve(ACL_MARKER);
        boolean done = Files.isRegularFile(marker) && readQuietly(marker).equals(access);
        List<List<String>> commands = done
                ? List.of(List.of("setfacl", "-m", access + "," + defaults, root.toString()))
                : List.of(List.of("setfacl", "-R", "-m", access, root.toString()),
                        List.of("find", root.toString(), "-type", "d", "-exec", "setfacl", "-m", defaults, "{}", "+"));
        for (List<String> command : commands) {
            HostCommandRunner.HostCommandResult result = hostCommandRunner.run(command, ACL_TIMEOUT);
            if (!result.succeeded()) {
                return Result.fail(NAME, "ACLs could not be set on " + root.getFileName()
                        + " (is the acl package installed and the filesystem mounted with ACL support?)");
            }
        }
        try {
            Files.writeString(marker, access);
        } catch (IOException ioException) {
            return Result.fail(NAME, "the ACL marker could not be written in " + root.getFileName());
        }
        return Result.pass(NAME, root.getFileName() + ": ACLs for container uids " + containerUids);
    }

    /** Both directions, through a real container running as {@code containerUid}. */
    Result probe(Path root, long containerUid, RootlessUidMapping mapping) {
        String label = root.getFileName() + " as uid " + containerUid;
        return startupProbes.withProbeFolder(root, probeFolder -> {
            try {
                Files.writeString(probeFolder.resolve("by-host"), "host\n");
                OneShotContainerResult containerWrite = startupProbes.run(root, probeFolder, containerUid + ":" + containerUid,
                        List.of("sh", "-c", "echo container > /workspace/by-container && echo container >> /workspace/by-host"));
                if (containerWrite.exitCode() != 0) {
                    return Result.fail(NAME, label + ": the container cannot write a folder or file the backend created");
                }
                Path byContainer = probeFolder.resolve("by-container");
                long ownerUid = ((Number) Files.getAttribute(byContainer, "unix:uid")).longValue();
                if (ownerUid != mapping.hostUidOf(containerUid)) {
                    return Result.fail(NAME, label + ": its files are owned by host uid " + ownerUid + ", expected "
                            + mapping.hostUidOf(containerUid) + " (check /etc/subuid and the rootless daemon's user)");
                }
                Files.writeString(byContainer, "host\n", StandardOpenOption.APPEND);
                return Result.pass(NAME, label + ": mapped to host uid " + ownerUid + ", both sides can write");
            } catch (IOException | RuntimeException noAccess) {
                return Result.fail(NAME, label + ": the backend cannot write a file the container created");
            }
        });
    }

    private static String readQuietly(Path marker) {
        try {
            return Files.readString(marker).strip();
        } catch (IOException ioException) {
            return "";
        }
    }

    private static Path absolute(String folder) {
        return Paths.get(folder).toAbsolutePath().normalize();
    }
}
