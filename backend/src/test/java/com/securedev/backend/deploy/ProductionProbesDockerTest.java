package com.securedev.backend.deploy;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.runtime.ContainerSecurityProperties;
import com.securedev.backend.runtime.DockerHostSecurity;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.OneShotContainerResult;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * J1 against this machine's Docker: the production probes run (seccomp filter visible inside a workspace-style
 * container, the file helper's kernel self-test), and a configured seccomp profile really reaches every container.
 * Rootless mode, AppArmor and the uid mapping can only be proven on the Linux server (docs/deploy-checklist.md).
 */
@EnabledIf("com.securedev.backend.runtime.DockerTestSupport#dockerWithBaseImageAvailable")
class ProductionProbesDockerTest {

    private Path root;
    private WorkspaceRuntimeProperties properties;

    @BeforeEach
    void folders() throws IOException {
        root = Files.createTempDirectory("securedev-itest-probes").toRealPath();
        properties = new WorkspaceRuntimeProperties(DockerTestSupport.dockerHost(), DockerTestSupport.BASE_IMAGE,
                "securedev-base-tauri:1", 0.5, 256L * 1024 * 1024, 64, Duration.ofMinutes(30), 3,
                root.resolve("workspaces").toString(), root.resolve("caches").toString(),
                root.resolve("toolchain-store").toString(), List.of());
    }

    @AfterEach
    void cleanUp() throws IOException {
        FileSystemUtils.deleteRecursively(root);
    }

    @Test
    void theConfinementAndKernelProbesRunHere() {
        DockerWorkspaceContainerRuntime runtime = new DockerWorkspaceContainerRuntime(properties, DockerTestSupport.testRuntimeInstance());
        StartupProbes probes = new StartupProbes(runtime, new WorkspaceContainerSpecFactoryImpl(properties,
                TestCompanies.runtimeFolders(properties)), properties);
        DockerHostSecurity security = runtime.dockerHostSecurity();
        assertTrue(security.seccomp(), "Docker reports seccomp");

        OneShotContainerResult confinement = probes.run(root, "1000:1000", List.of("sh", "-c",
                "grep '^Seccomp:' /proc/self/status; printf 'apparmor=%s\\n' \"$(cat /proc/self/attr/current 2>/dev/null)\""));
        assertEquals(StartupCheck.Status.PASS, DockerConfinementCheck.evaluateProbe(confinement.standardOutput(), false)
                .getFirst().status(), confinement.standardOutput());

        OneShotContainerResult selfTest = probes.run(root, "1000:1000",
                List.of(DockerWorkspaceContainerRuntime.FILE_HELPER_PATH, "self-test"));
        assertEquals(0, selfTest.exitCode(), "openat2/renameat2 on this kernel (native image)");
    }

    @Test
    void aConfiguredSeccompProfileReachesTheContainers() throws IOException {
        Path profile = Files.writeString(root.resolve("deny-mkdir.json"), """
                {"defaultAction":"SCMP_ACT_ALLOW","syscalls":[{"names":["mkdir","mkdirat"],"action":"SCMP_ACT_ERRNO"}]}
                """);
        DockerWorkspaceContainerRuntime strict = new DockerWorkspaceContainerRuntime(properties,
                DockerTestSupport.testRuntimeInstance(), new ContainerSecurityProperties("", profile.toString()));
        StartupProbes probes = new StartupProbes(strict, new WorkspaceContainerSpecFactoryImpl(properties,
                TestCompanies.runtimeFolders(properties)), properties);
        assertNotEquals(0, probes.run(root, "1000:1000", List.of("mkdir", "/workspace/x")).exitCode(), "mkdir is denied");

        DockerWorkspaceContainerRuntime normal = new DockerWorkspaceContainerRuntime(properties, DockerTestSupport.testRuntimeInstance());
        StartupProbes normalProbes = new StartupProbes(normal, new WorkspaceContainerSpecFactoryImpl(properties,
                TestCompanies.runtimeFolders(properties)), properties);
        assertEquals(0, normalProbes.run(root, "1000:1000", List.of("mkdir", "/workspace/x")).exitCode());
    }
}
