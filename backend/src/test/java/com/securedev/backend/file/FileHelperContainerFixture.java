package com.securedev.backend.file;

import com.securedev.backend.company.TestCompanies;
import com.github.dockerjava.api.DockerClient;
import com.securedev.backend.antileak.WorkspaceFileReadLimiter;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.runtime.ContainerCommandResult;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerImage;
import com.securedev.backend.runtime.WorkspaceContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.TerminalSessionRegistry;
import com.securedev.backend.terminal.WorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerRepository;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.terminal.WorkspaceWorkTreeGuardImpl;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceGitLocksImpl;
import com.securedev.backend.workspace.WorkspaceService;
import com.securedev.backend.workspace.WorkspaceStorageLocator;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Feature C2 real-Docker tests: a labelled test container (own instance id, never the live ones) from the image under
 * test, its work tree in a fresh system temp folder, and the real services wired to the real file helper. The image
 * is securedev-base:1, or -Dsecuredev.test.base-image=... (e.g. an amd64 build run under emulation).
 */
final class FileHelperContainerFixture implements AutoCloseable {

    private final Long companyId = 1L;

    final Path testRoot;
    final Path workTree;
    /** Stands for any host folder outside the workspace (a link may name it; nothing may ever change it). */
    final Path outsideFolder;
    final String workspaceId;
    final WorkspaceContainerRuntime runtime;
    final String containerId;
    final WorkspaceWorkTreeGuardImpl workTreeGuard;
    final WorkspaceFileContentServiceImpl contentService;
    final WorkspaceFileCreationServiceImpl creationService;
    final WorkspaceFileRenameDeleteServiceImpl renameDeleteService;
    final DockerWorkspaceFileHelper fileHelper;
    final WorkspaceFileServiceImpl listService;

    static String imageName() {
        return System.getProperty("securedev.test.base-image", DockerTestSupport.BASE_IMAGE);
    }

    /** Used by {@code @EnabledIf}: the image under test is present. */
    static boolean dockerWithImageUnderTest() {
        return imageArchitecture() != null;
    }

    /** Used by {@code @EnabledIf}: present AND for Docker's own architecture (no emulator: openat2 is available). */
    static boolean nativeImageUnderTest() {
        return dockerWithImageUnderTest() && !emulated();
    }

    /** amd64 on an arm64 Mac (or the other way round) runs under an emulator without openat2. */
    static boolean emulated() {
        try (DockerClient dockerClient = DockerTestSupport.createDockerClient()) {
            String dockerArchitecture = dockerClient.infoCmd().exec().getArchitecture();
            String normalized = "x86_64".equals(dockerArchitecture) ? "amd64"
                    : "aarch64".equals(dockerArchitecture) ? "arm64" : dockerArchitecture;
            return !normalized.equals(imageArchitecture());
        } catch (Exception dockerUnavailable) {
            return false;
        }
    }

    private static String imageArchitecture() {
        try (DockerClient dockerClient = DockerTestSupport.createDockerClient()) {
            return dockerClient.inspectImageCmd(imageName()).exec().getArch();
        } catch (Exception dockerUnavailable) {
            return null;
        }
    }

    /** @param sharedFolderPath null = the owner (whole project) */
    FileHelperContainerFixture(String sharedFolderPath) throws IOException {
        testRoot = Files.createTempDirectory("securedev-file-helper-test").toRealPath();
        workspaceId = "ws-fh" + UUID.randomUUID().toString().substring(0, 8);
        workTree = Files.createDirectories(testRoot.resolve("workspaces").resolve(workspaceId));
        outsideFolder = Files.createDirectories(testRoot.resolve("outside"));
        WorkspaceRuntimeProperties runtimeProperties = new WorkspaceRuntimeProperties(
                DockerTestSupport.dockerHost(), imageName(), "securedev-base-tauri:1", 1.0,
                512L * 1024 * 1024, 128, Duration.ofMinutes(30), 3,
                testRoot.resolve("workspaces").toString(), testRoot.resolve("caches").toString(),
                testRoot.resolve("toolchain-store").toString(), List.of());
        runtime = new DockerWorkspaceContainerRuntime(runtimeProperties, DockerTestSupport.testRuntimeInstance());
        containerId = runtime.createContainer(new WorkspaceContainerSpecFactoryImpl(runtimeProperties, TestCompanies.runtimeFolders(runtimeProperties))
                .createWorkspaceContainerSpec(new WorkspaceContainerRequest(1L, workspaceId, workTree,
                        WorkspaceContainerImage.BASE, testRoot.resolve("toolchain-store").resolve("linux-test"),
                        List.of())));
        runtime.startContainer(containerId);

        WorkspaceContainer workspaceContainer = new WorkspaceContainer(companyId, workspaceId, 1L);
        workspaceContainer.markRunning(containerId, "test", Instant.now());
        WorkspaceContainerRepository workspaceContainerRepository = mock(WorkspaceContainerRepository.class);
        when(workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyId, workspaceId)).thenReturn(Optional.of(workspaceContainer));
        WorkspaceStorageLocator workspaceStorageLocator = mock(WorkspaceStorageLocator.class);
        when(workspaceStorageLocator.workTreePathOf(workspaceId)).thenReturn(workTree);
        workTreeGuard = new WorkspaceWorkTreeGuardImpl(workspaceContainerRepository, runtime, workspaceStorageLocator, TestCompanies.fixedContext(companyId));

        // The database may still say "running" after the container stopped: the helper then starts it once.
        WorkspaceContainerService workspaceContainerService = mock(WorkspaceContainerService.class);
        when(workspaceContainerService.findRunningWorkspaceContainer(workspaceId))
                .thenReturn(Optional.of(new RunningWorkspaceContainer(workspaceId, containerId, 1L)));
        when(workspaceContainerService.ensureWorkspaceContainerRunning(any(), anyString())).thenAnswer(invocation -> {
            runtime.startContainer(containerId);
            return new RunningWorkspaceContainer(workspaceId, containerId, 1L);
        });
        fileHelper = new DockerWorkspaceFileHelper(workspaceContainerService, runtime,
                workTreeGuard, mock(TerminalSessionRegistry.class));

        WorkspaceService workspaceService = mock(WorkspaceService.class);
        when(workspaceService.requireWorkspaceAccess(any(), anyString())).thenReturn(new WorkspaceAccessContext(
                workspaceId, workTree, new ProjectAccessGrant(1L, 1L,
                sharedFolderPath == null ? ProjectMemberRole.OWNER : ProjectMemberRole.MEMBER, sharedFolderPath)));
        CurrentUserProvider currentUserProvider = mock(CurrentUserProvider.class);
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(1L);
        AuditService auditService = mock(AuditService.class);
        WorkspacePathResolverImpl resolver = new WorkspacePathResolverImpl(workspaceService, currentUserProvider,
                auditService);
        WorkspaceFileWriteLimiter noWriteLimit = mock(WorkspaceFileWriteLimiter.class);
        contentService = new WorkspaceFileContentServiceImpl(resolver, auditService,
                mock(WorkspaceFileReadLimiter.class), new WorkspaceGitLocksImpl(), noWriteLimit, fileHelper);
        creationService = new WorkspaceFileCreationServiceImpl(resolver, auditService, new WorkspaceGitLocksImpl(),
                noWriteLimit, fileHelper);
        listService = new WorkspaceFileServiceImpl(resolver, fileHelper);
        renameDeleteService = new WorkspaceFileRenameDeleteServiceImpl(resolver, auditService, new WorkspaceGitLocksImpl(),
                noWriteLimit, fileHelper);
    }

    /** bash in the container as dev (1000), from /workspace: stands for the member's terminal. */
    ContainerCommandResult inContainer(String bashScript, Duration timeout) {
        return runtime.runCommandInContainer(containerId, "1000:1000", "/workspace", List.of("bash", "-c", bashScript),
                timeout, 64 * 1024);
    }

    @Override
    public void close() throws IOException {
        runtime.findWorkspaceContainers(1L, workspaceId)
                .forEach(summary -> runtime.removeContainer(summary.containerId()));
        FileSystemUtils.deleteRecursively(testRoot);
    }
}
