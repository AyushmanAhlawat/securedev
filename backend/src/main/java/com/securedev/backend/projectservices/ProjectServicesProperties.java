package com.securedev.backend.projectservices;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Map;

/**
 * Project services (Feature I3), from {@code securedev.project-services.*}: dev databases/caches next to a
 * workspace, dev env values and one-time setup commands, all defined by the project and confirmed by the owner.
 *
 * @param approvedImages          "image:tag" (as written in services.yaml) → its pinned digest and port; only
 *                                these images can ever be used
 * @param maxServices             services per project
 * @param maxEnvValues            env values per project (workspace env + all service env together)
 * @param maxSetupCommands        setup commands per project
 * @param maxRunCommands          named run commands per project (used by app preview later)
 * @param setupTimeout            time limit for one workspace's setup commands together
 * @param setupLogMaxBytes        setup output kept per workspace (the rest is cut)
 * @param serviceDataRootDirectory private per-workspace service data: &lt;root&gt;/&lt;workspaceId&gt;/&lt;alias&gt;
 * @param serviceCpuLimit         CPUs per service container
 * @param serviceMemoryBytes      memory per service container (no swap)
 * @param servicePidsLimit        processes per service container
 * @param proposeOnConnect        read .securedev/services.yaml right after a project is connected (off in tests)
 * @param prefetchImages          pull a confirmed definition's images in the background (off in tests)
 */
@ConfigurationProperties(prefix = "securedev.project-services")
public record ProjectServicesProperties(
        Map<String, ApprovedServiceImage> approvedImages,
        @DefaultValue("4") int maxServices,
        @DefaultValue("50") int maxEnvValues,
        @DefaultValue("20") int maxSetupCommands,
        @DefaultValue("10") int maxRunCommands,
        @DefaultValue("15m") Duration setupTimeout,
        @DefaultValue("262144") int setupLogMaxBytes,
        @DefaultValue("service-data") String serviceDataRootDirectory,
        @DefaultValue("1.0") double serviceCpuLimit,
        @DefaultValue("1073741824") long serviceMemoryBytes,
        @DefaultValue("256") long servicePidsLimit,
        @DefaultValue("true") boolean proposeOnConnect,
        @DefaultValue("true") boolean prefetchImages
) {

    public ProjectServicesProperties {
        approvedImages = approvedImages == null ? Map.of() : Map.copyOf(approvedImages);
    }

    /**
     * How one approved image runs (Part 2). Never root; only dataPath (the private data folder) and the tmpfs
     * paths are writable; the command makes it listen on 127.0.0.1 only.
     *
     * @param digest         "sha256:…" of the image index; the server pulls exactly this
     * @param port           the port the service listens on (localhost inside the workspace)
     * @param containerUser  "uid:gid" the image's own service user (e.g. 999:999)
     * @param dataPath       where the image keeps its data (the private per-workspace folder is mounted there)
     * @param tmpfsPaths     other paths the image must write (tmpfs, owned by containerUser)
     * @param command        the server command (listening on 127.0.0.1 only)
     * @param initDirectory  where an init/seed file is mounted read-only (null: the image has none)
     */
    public record ApprovedServiceImage(String digest, int port, String containerUser, String dataPath,
                                       java.util.List<String> tmpfsPaths, java.util.List<String> command,
                                       String initDirectory) {

        public ApprovedServiceImage {
            tmpfsPaths = tmpfsPaths == null ? java.util.List.of() : java.util.List.copyOf(tmpfsPaths);
            command = command == null ? java.util.List.of() : java.util.List.copyOf(command);
        }

        /** Image name without the tag, e.g. "mongo" for "mongo:7". */
        public static String repositoryOf(String imageWithTag) {
            int colon = imageWithTag.indexOf(':');
            return colon < 0 ? imageWithTag : imageWithTag.substring(0, colon);
        }
    }
}
