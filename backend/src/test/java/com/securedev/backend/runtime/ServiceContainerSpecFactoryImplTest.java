package com.securedev.backend.runtime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Feature I3 (S.6, S.10): forbidden settings never reach Docker; the lockdown is always applied. */
class ServiceContainerSpecFactoryImplTest {

    private static final String CONTAINER_ID = "ab".repeat(32);

    @TempDir
    Path temporaryDirectory;

    private Path root;
    private Path workspaceDirectory;
    private ServiceContainerSpecFactory serviceContainerSpecFactory;

    @BeforeEach
    void roots() throws IOException {
        root = temporaryDirectory.toRealPath();
        workspaceDirectory = Files.createDirectories(root.resolve("workspaces/ws-sf12345"));
        Files.writeString(workspaceDirectory.resolve("seed.sql"), "create table t (id int);\n");
        serviceContainerSpecFactory = new ServiceContainerSpecFactoryImpl(new WorkspaceRuntimeProperties(
                "unix:///var/run/docker.sock", "b", "t", 1.0, 1L, 1, Duration.ofMinutes(30), 3,
                root.resolve("workspaces").toString(), root.resolve("caches").toString(),
                root.resolve("toolchain-store").toString(), List.of(root.resolve("git-stores").toString())));
    }

    private ServiceContainerRequest request(UnaryOperator<ServiceContainerRequest> change) {
        ServiceContainerRequest valid = new ServiceContainerRequest(1L, "ws-sf12345", "db",
                "postgres@sha256:" + "c".repeat(64), CONTAINER_ID, "999:999", Map.of("POSTGRES_PASSWORD", "dev"),
                List.of("postgres", "-c", "listen_addresses=127.0.0.1"), root.resolve("service-data"),
                root.resolve("service-data/ws-sf12345/db"), "/var/lib/postgresql/data",
                List.of("/var/run/postgresql", "/tmp"), workspaceDirectory.resolve("seed.sql"),
                "/docker-entrypoint-initdb.d", workspaceDirectory, 0.5, 268_435_456L, 64, "0123456789abcdef");
        return change.apply(valid);
    }

    private static ServiceContainerRequest with(ServiceContainerRequest r, String user, String image, String containerId,
                                                Path dataDirectory, Path initFile, String dataPath,
                                                Map<String, String> env) {
        return new ServiceContainerRequest(r.companyId(), r.workspaceId(), r.alias(), image, containerId, user, env, r.command(),
                r.dataRootDirectory(), dataDirectory, dataPath, r.tmpfsPaths(), initFile, r.initDirectory(),
                r.workspaceDirectory(), r.cpuLimit(), r.memoryBytes(), r.pidsLimit(), r.fingerprint());
    }

    @Test
    void aValidRequestIsLockedDown() {
        ServiceContainerSpec serviceSpec = serviceContainerSpecFactory.createServiceContainerSpec(request(r -> r));

        assertEquals("securedev-ws-sf12345-db", serviceSpec.containerName());
        assertEquals("container:" + CONTAINER_ID, serviceSpec.networkMode());
        assertEquals("999:999", serviceSpec.containerUser());
        assertEquals(List.of("ALL"), serviceSpec.droppedCapabilities());
        assertEquals(List.of("no-new-privileges:true"), serviceSpec.securityOptions());
        assertEquals(2, serviceSpec.mounts().size());
        assertFalse(serviceSpec.mounts().get(0).readOnly());
        assertTrue(serviceSpec.mounts().get(1).readOnly());
        assertEquals("/docker-entrypoint-initdb.d/seed.sql", serviceSpec.mounts().get(1).containerPath());
        assertTrue(serviceSpec.tmpfsMounts().get("/tmp").contains("noexec"));
        assertTrue(Files.isDirectory(root.resolve("service-data/ws-sf12345/db")), "created inside its root");
        assertFalse(serviceSpec.toString().contains("POSTGRES_PASSWORD"));
    }

    @Test
    void forbiddenSettingsNeverReachDocker() throws IOException {
        Path outside = Files.writeString(root.resolve("outside.sql"), "drop table t;\n");
        Files.createSymbolicLink(workspaceDirectory.resolve("linked.sql"), outside);
        Path dataRoot = root.resolve("service-data");
        List<UnaryOperator<ServiceContainerRequest>> refused = List.of(
                r -> with(r, "0:0", r.imageReference(), r.workspaceContainerId(), r.dataDirectory(), r.initFile(), r.dataContainerPath(), r.environment()),
                r -> with(r, "root", r.imageReference(), r.workspaceContainerId(), r.dataDirectory(), r.initFile(), r.dataContainerPath(), r.environment()),
                r -> with(r, "999:0", r.imageReference(), r.workspaceContainerId(), r.dataDirectory(), r.initFile(), r.dataContainerPath(), r.environment()),
                r -> with(r, "999:999", "postgres:16", r.workspaceContainerId(), r.dataDirectory(), r.initFile(), r.dataContainerPath(), r.environment()),
                r -> with(r, "999:999", r.imageReference(), "host", r.dataDirectory(), r.initFile(), r.dataContainerPath(), r.environment()),
                r -> with(r, "999:999", r.imageReference(), "securedev-egress", r.dataDirectory(), r.initFile(), r.dataContainerPath(), r.environment()),
                r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(), dataRoot, r.initFile(), r.dataContainerPath(), r.environment()),
                r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(), root.resolve("elsewhere/db"), r.initFile(), r.dataContainerPath(), r.environment()),
                r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(), dataRoot.resolve("../workspaces/x"), r.initFile(), r.dataContainerPath(), r.environment()),
                r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(), r.dataDirectory(), outside, r.dataContainerPath(), r.environment()),
                r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(), r.dataDirectory(), workspaceDirectory.resolve("linked.sql"), r.dataContainerPath(), r.environment()),
                r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(), r.dataDirectory(), r.initFile(), "/var/run/docker.sock", r.environment()),
                r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(), r.dataDirectory(), r.initFile(), "/", r.environment()),
                r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(), r.dataDirectory(), r.initFile(), "/etc", r.environment()),
                r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(), r.dataDirectory(), r.initFile(), r.dataContainerPath(), Map.of("X", "a\nb")),
                r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(), r.dataDirectory(), r.initFile(), r.dataContainerPath(), Map.of("BAD-NAME", "x")));
        for (int index = 0; index < refused.size(); index++) {
            UnaryOperator<ServiceContainerRequest> change = refused.get(index);
            WorkspaceContainerSpecRefusedException refusal = assertThrows(WorkspaceContainerSpecRefusedException.class,
                    () -> serviceContainerSpecFactory.createServiceContainerSpec(request(change)), "case " + index);
            assertFalse(refusal.getMessage().contains(root.toString()), "no host path in the message");
        }
        Files.createSymbolicLink(dataRoot.resolve("ws-sf12345").resolve("escape"), root.resolve("caches"));
        assertThrows(WorkspaceContainerSpecRefusedException.class, () -> serviceContainerSpecFactory.createServiceContainerSpec(
                request(r -> with(r, "999:999", r.imageReference(), r.workspaceContainerId(),
                        dataRoot.resolve("ws-sf12345/escape"), r.initFile(), r.dataContainerPath(), r.environment()))),
                "a link out of the data root");
    }
}
