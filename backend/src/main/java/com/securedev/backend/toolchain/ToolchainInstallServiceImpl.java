package com.securedev.backend.toolchain;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.config.ToolchainAsyncConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

@Service
public class ToolchainInstallServiceImpl implements ToolchainInstallService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ToolchainInstallServiceImpl.class);
    private static final String STAGING_FOLDER_PREFIX = ".staging-";

    private final ToolchainInstallRepository toolchainInstallRepository;
    private final ToolchainStoreLocator toolchainStoreLocator;
    private final MiseInstallerRunner miseInstallerRunner;
    private final AuditService auditService;
    private final TaskExecutor toolchainInstallExecutor;
    private final Path storeRootDirectory;
    /** One lock per tool@version@arch, plus the keys whose install is queued or running right now. */
    private final ConcurrentHashMap<String, ReentrantLock> installLocks = new ConcurrentHashMap<>();
    private final Set<String> inFlightInstallKeys = ConcurrentHashMap.newKeySet();

    public ToolchainInstallServiceImpl(ToolchainInstallRepository toolchainInstallRepository,
                                       ToolchainStoreLocator toolchainStoreLocator,
                                       MiseInstallerRunner miseInstallerRunner,
                                       AuditService auditService,
                                       @Qualifier(ToolchainAsyncConfig.TOOLCHAIN_INSTALL_EXECUTOR)
                                       TaskExecutor toolchainInstallExecutor,
                                       ToolchainProperties toolchainProperties) {
        this.toolchainInstallRepository = toolchainInstallRepository;
        this.toolchainStoreLocator = toolchainStoreLocator;
        this.miseInstallerRunner = miseInstallerRunner;
        this.auditService = auditService;
        this.toolchainInstallExecutor = toolchainInstallExecutor;
        this.storeRootDirectory = Paths.get(toolchainProperties.storeRootDirectory()).toAbsolutePath().normalize();
    }

    @Override
    public ToolchainInstallState requestToolchainInstall(String toolName, String exactVersion,
                                                         Long requestingUserAccountId, Long sharedProjectId) {
        String architecture = toolchainStoreLocator.architectureFolder();
        Path installDirectory = toolchainStoreLocator.installDirectoryOf(toolName, exactVersion); // validates both
        String installKey = toolName + "@" + exactVersion + "/" + architecture;
        ReentrantLock installLock = installLocks.computeIfAbsent(installKey, key -> new ReentrantLock());
        installLock.lock();
        try {
            ToolchainInstall toolchainInstall = toolchainInstallRepository
                    .findByToolNameAndToolVersionAndArchitecture(toolName, exactVersion, architecture)
                    .orElseGet(() -> new ToolchainInstall(toolName, exactVersion, architecture));
            if (toolchainInstall.getState() == ToolchainInstallState.READY
                    && Files.isDirectory(installDirectory, LinkOption.NOFOLLOW_LINKS)) {
                return ToolchainInstallState.READY;
            }
            if (inFlightInstallKeys.contains(installKey)) {
                return toolchainInstall.getState();
            }
            toolchainInstall.markQueued();
            Long toolchainInstallId = toolchainInstallRepository.save(toolchainInstall).getToolchainInstallId();
            return queueInstall(installKey, toolchainInstallId, requestingUserAccountId, sharedProjectId);
        } finally {
            installLock.unlock();
        }
    }

    private ToolchainInstallState queueInstall(String installKey, Long toolchainInstallId,
                                               Long requestingUserAccountId, Long sharedProjectId) {
        inFlightInstallKeys.add(installKey);
        try {
            toolchainInstallExecutor.execute(() -> {
                try {
                    runToolchainInstall(toolchainInstallId, requestingUserAccountId, sharedProjectId);
                } finally {
                    inFlightInstallKeys.remove(installKey);
                }
            });
            return ToolchainInstallState.QUEUED;
        } catch (TaskRejectedException queueFull) {
            inFlightInstallKeys.remove(installKey);
            failInstall(toolchainInstallId, "install queue is full", requestingUserAccountId, sharedProjectId);
            return ToolchainInstallState.FAILED;
        }
    }

    /** Stage → mise install → check → atomic move into the store → READY. Any failure → FAILED, staging deleted. */
    private void runToolchainInstall(Long toolchainInstallId, Long requestingUserAccountId, Long sharedProjectId) {
        ToolchainInstall toolchainInstall = updateInstall(toolchainInstallId, ToolchainInstall::markInstalling);
        String toolName = toolchainInstall.getToolName();
        String exactVersion = toolchainInstall.getToolVersion();
        Path stagingDirectory = toolchainStoreLocator.stagingRootDirectory().resolve(UUID.randomUUID().toString());
        try {
            Files.createDirectories(stagingDirectory);
            miseInstallerRunner.installIntoStaging(toolName, exactVersion, stagingDirectory);
            Path stagedVersionDirectory =
                    miseInstallerRunner.finishInstalledVersionDirectory(toolName, exactVersion, stagingDirectory);
            ToolchainInstallManifest installManifest = ToolchainInstallManifest.of(stagedVersionDirectory);
            String binRelativePath = Files.isDirectory(stagedVersionDirectory.resolve("bin"), LinkOption.NOFOLLOW_LINKS)
                    ? "bin" : "";
            moveIntoStore(stagedVersionDirectory, toolchainStoreLocator.installDirectoryOf(toolName, exactVersion));
            deleteStagingDirectory(stagingDirectory); // READY means fully done, staging included
            updateInstall(toolchainInstallId, readyInstall ->
                    readyInstall.markReady(binRelativePath, installManifest.sizeBytes(), installManifest.manifestSha256()));
            auditService.recordAuditEvent(AuditEventType.TOOLCHAIN_INSTALLED, requestingUserAccountId, sharedProjectId,
                    toolName + "@" + exactVersion + " " + toolchainInstall.getArchitecture()
                            + " (" + installManifest.sizeBytes() / (1024 * 1024) + " MB)");
        } catch (ToolchainInstallerException installerFailure) {
            // FAILED, like READY, means fully done: staging is deleted before the state changes.
            deleteStagingDirectory(stagingDirectory);
            failInstall(toolchainInstallId, installerFailure.getMessage(), requestingUserAccountId, sharedProjectId);
        } catch (IOException ioFailure) {
            deleteStagingDirectory(stagingDirectory);
            failInstall(toolchainInstallId, "file operation failed", requestingUserAccountId, sharedProjectId);
        } catch (RuntimeException unexpectedFailure) {
            LOGGER.warn("Toolchain install failed ({})", unexpectedFailure.getClass().getSimpleName());
            deleteStagingDirectory(stagingDirectory);
            failInstall(toolchainInstallId, "unexpected error", requestingUserAccountId, sharedProjectId);
        } finally {
            deleteStagingDirectory(stagingDirectory); // safety net
        }
    }

    /** Same disk (both inside the store root), so the move is atomic: a half-copied version is never visible. */
    private void moveIntoStore(Path stagedVersionDirectory, Path installDirectory) throws IOException {
        if (!toolchainStoreLocator.isInsideArchitectureStore(installDirectory)) {
            throw new ToolchainInstallerException("Install folder is outside the store");
        }
        Files.createDirectories(installDirectory.getParent());
        if (Files.exists(installDirectory, LinkOption.NOFOLLOW_LINKS)) {
            FileSystemUtils.deleteRecursively(installDirectory); // leftover of an earlier failed run, never READY
        }
        Files.move(stagedVersionDirectory, installDirectory, StandardCopyOption.ATOMIC_MOVE);
    }

    private void failInstall(Long toolchainInstallId, String safeFailureReason,
                             Long requestingUserAccountId, Long sharedProjectId) {
        ToolchainInstall failedInstall = updateInstall(toolchainInstallId,
                toolchainInstall -> toolchainInstall.markFailed(safeFailureReason));
        LOGGER.warn("Toolchain install {}@{} failed: {}", failedInstall.getToolName(), failedInstall.getToolVersion(),
                safeFailureReason);
        auditService.recordAuditEvent(AuditEventType.TOOLCHAIN_INSTALL_FAILED, requestingUserAccountId, sharedProjectId,
                failedInstall.getToolName() + "@" + failedInstall.getToolVersion() + " "
                        + failedInstall.getArchitecture() + ": " + safeFailureReason);
    }

    private ToolchainInstall updateInstall(Long toolchainInstallId, Consumer<ToolchainInstall> change) {
        ToolchainInstall toolchainInstall = toolchainInstallRepository.findById(toolchainInstallId).orElseThrow();
        change.accept(toolchainInstall);
        return toolchainInstallRepository.save(toolchainInstall);
    }

    @Override
    public Optional<ToolchainInstall> findToolchainInstall(String toolName, String exactVersion) {
        return toolchainInstallRepository.findByToolNameAndToolVersionAndArchitecture(
                toolName, exactVersion, toolchainStoreLocator.architectureFolder());
    }

    @Override
    public void markToolchainInstallUsed(String toolName, String exactVersion) {
        findToolchainInstall(toolName, exactVersion).ifPresent(toolchainInstall -> {
            toolchainInstall.markUsed(Instant.now());
            toolchainInstallRepository.save(toolchainInstall);
        });
    }

    @Override
    @Transactional
    public int failInterruptedToolchainInstalls() {
        deleteAllStagingDirectories();
        return toolchainInstallRepository.failUnfinishedToolchainInstalls(
                EnumSet.of(ToolchainInstallState.QUEUED, ToolchainInstallState.INSTALLING),
                ToolchainInstallState.FAILED, "interrupted by a restart");
    }

    /** Every ".staging-*" folder directly in the store root (no Docker call needed at startup). */
    private void deleteAllStagingDirectories() {
        if (!Files.isDirectory(storeRootDirectory)) {
            return;
        }
        try (DirectoryStream<Path> stagingRoots = Files.newDirectoryStream(storeRootDirectory, STAGING_FOLDER_PREFIX + "*")) {
            for (Path stagingRoot : stagingRoots) {
                if (!Files.isSymbolicLink(stagingRoot)) {
                    FileSystemUtils.deleteRecursively(stagingRoot);
                }
            }
        } catch (IOException ioException) {
            LOGGER.warn("Old toolchain staging folders were not deleted ({})", ioException.getClass().getSimpleName());
        }
    }

    private void deleteStagingDirectory(Path stagingDirectory) {
        if (!stagingDirectory.normalize().startsWith(toolchainStoreLocator.stagingRootDirectory())) {
            return;
        }
        try {
            FileSystemUtils.deleteRecursively(stagingDirectory);
        } catch (IOException ioException) {
            LOGGER.warn("Toolchain staging folder was not deleted ({})", ioException.getClass().getSimpleName());
        }
    }
}
