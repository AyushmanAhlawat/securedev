package com.securedev.backend.toolchain;

import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;

@Component
public class ToolchainStoreCleanerImpl implements ToolchainStoreCleaner {

    private static final Logger LOGGER = LoggerFactory.getLogger(ToolchainStoreCleanerImpl.class);

    private final ToolchainInstallRepository toolchainInstallRepository;
    private final ProjectToolchainRepository projectToolchainRepository;
    private final ToolchainStoreLocator toolchainStoreLocator;
    private final ToolchainProperties toolchainProperties;
    private final Clock clock;

    @Autowired
    public ToolchainStoreCleanerImpl(ToolchainInstallRepository toolchainInstallRepository,
                                     ProjectToolchainRepository projectToolchainRepository,
                                     ToolchainStoreLocator toolchainStoreLocator,
                                     ToolchainProperties toolchainProperties) {
        this(toolchainInstallRepository, projectToolchainRepository, toolchainStoreLocator, toolchainProperties,
                Clock.systemUTC());
    }

    ToolchainStoreCleanerImpl(ToolchainInstallRepository toolchainInstallRepository,
                              ProjectToolchainRepository projectToolchainRepository,
                              ToolchainStoreLocator toolchainStoreLocator,
                              ToolchainProperties toolchainProperties, Clock clock) {
        this.toolchainInstallRepository = toolchainInstallRepository;
        this.projectToolchainRepository = projectToolchainRepository;
        this.toolchainStoreLocator = toolchainStoreLocator;
        this.toolchainProperties = toolchainProperties;
        this.clock = clock;
    }

    /** Every day at 03:30 server time. */
    @Scheduled(cron = "0 30 3 * * *")
    void deleteUnusedToolchainsDaily() {
        try {
            int deletedCount = deleteUnusedToolchains();
            LOGGER.info("Toolchain store cleaner: {} unused version(s) deleted", deletedCount);
        } catch (WorkspaceContainerRuntimeException dockerUnavailable) {
            LOGGER.warn("Toolchain store cleaner skipped: {}", dockerUnavailable.getMessage());
        }
    }

    @Override
    public int deleteUnusedToolchains() {
        Instant unusedSince = clock.instant().minus(toolchainProperties.cleanupAge());
        int deletedCount = 0;
        for (ToolchainInstall toolchainInstall : toolchainInstallRepository.findAllByArchitecture(
                toolchainStoreLocator.architectureFolder())) {
            if (isDeletable(toolchainInstall, unusedSince) && deleteInstall(toolchainInstall)) {
                deletedCount++;
            }
        }
        return deletedCount;
    }

    /** READY or FAILED, not confirmed by any project, and last used (or created) before the cutoff. */
    private boolean isDeletable(ToolchainInstall toolchainInstall, Instant unusedSince) {
        if (toolchainInstall.getState() != ToolchainInstallState.READY
                && toolchainInstall.getState() != ToolchainInstallState.FAILED) {
            return false;
        }
        if (projectToolchainRepository.existsByToolNameAndExactVersionAndState(toolchainInstall.getToolName(),
                toolchainInstall.getToolVersion(), ProjectToolchainState.CONFIRMED)) {
            return false;
        }
        Instant lastUsedAt = toolchainInstall.getLastUsedAt() != null
                ? toolchainInstall.getLastUsedAt()
                : toolchainInstall.getCreatedAt();
        return lastUsedAt != null && lastUsedAt.isBefore(unusedSince);
    }

    private boolean deleteInstall(ToolchainInstall toolchainInstall) {
        Path installDirectory = toolchainStoreLocator.installDirectoryOf(
                toolchainInstall.getToolName(), toolchainInstall.getToolVersion());
        if (!toolchainStoreLocator.isInsideArchitectureStore(installDirectory)) {
            LOGGER.error("Toolchain {}@{} not deleted: folder is outside the store",
                    toolchainInstall.getToolName(), toolchainInstall.getToolVersion());
            return false;
        }
        try {
            FileSystemUtils.deleteRecursively(installDirectory);
        } catch (IOException ioException) {
            LOGGER.warn("Toolchain {}@{} not deleted ({})", toolchainInstall.getToolName(),
                    toolchainInstall.getToolVersion(), ioException.getClass().getSimpleName());
            return false;
        }
        toolchainInstallRepository.delete(toolchainInstall);
        return true;
    }
}
