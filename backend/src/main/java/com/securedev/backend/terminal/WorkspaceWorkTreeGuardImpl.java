package com.securedev.backend.terminal;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.runtime.WorkspaceContainerSummary;
import com.securedev.backend.workspace.WorkspaceStorageLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

@Component
public class WorkspaceWorkTreeGuardImpl implements WorkspaceWorkTreeGuard {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceWorkTreeGuardImpl.class);
    static final String WORKSPACE_BUSY_MESSAGE = "The workspace is busy; try again";

    private final WorkspaceContainerRepository workspaceContainerRepository;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final WorkspaceStorageLocator workspaceStorageLocator;
    private final CompanyContext companyContext;
    private final Map<String, ReentrantLock> workTreeLocks = new ConcurrentHashMap<>();

    public WorkspaceWorkTreeGuardImpl(WorkspaceContainerRepository workspaceContainerRepository,
                                      WorkspaceContainerRuntime workspaceContainerRuntime,
                                      WorkspaceStorageLocator workspaceStorageLocator,
                                      CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceContainerRepository = workspaceContainerRepository;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.workspaceStorageLocator = workspaceStorageLocator;
    }

    @Override
    public <T> T whileContainerPaused(String workspaceId, Collection<String> checkedRelativePaths,
                                      Supplier<T> hostWork) {
        return withWorkTreeLock(workspaceId, () -> {
            Optional<String> pausedContainerId = pauseRunningWorkspaceContainer(workspaceId);
            try {
                requireNoLinkedFolders(workspaceStorageLocator.workTreePathOf(workspaceId), checkedRelativePaths);
                return hostWork.get();
            } finally {
                pausedContainerId.ifPresent(containerId -> unpause(workspaceId, containerId));
            }
        });
    }

    @Override
    public <T> T withWorkTreeLock(String workspaceId, Supplier<T> work) {
        ReentrantLock workTreeLock = workTreeLocks.computeIfAbsent(workspaceId, id -> new ReentrantLock());
        workTreeLock.lock();
        try {
            return work.get();
        } finally {
            workTreeLock.unlock();
        }
    }

    /** After a crash in the middle of a pause: every paused container of this installation continues. */
    @EventListener(ApplicationReadyEvent.class)
    public void continuePausedContainersAfterRestart() {
        try {
            for (String containerId : workspaceContainerRuntime.findPausedManagedContainerIds()) {
                workspaceContainerRuntime.unpauseContainer(containerId);
                LOGGER.warn("A workspace container was still paused after a restart; it continues now");
            }
        } catch (WorkspaceContainerRuntimeException dockerUnavailable) {
            LOGGER.warn("Paused workspace containers not checked at startup: {}", dockerUnavailable.getMessage());
        }
    }

    /**
     * Only the workspace container mounts the work tree (service containers have their own data folders). A workspace
     * that never had a container needs no Docker call. Docker failing = no git work (fail closed).
     */
    private Optional<String> pauseRunningWorkspaceContainer(String workspaceId) {
        Optional<String> containerId = workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                .map(WorkspaceContainer::getContainerId);
        if (containerId.isEmpty()) {
            return Optional.empty();
        }
        try {
            boolean running = workspaceContainerRuntime.findContainer(containerId.get())
                    .map(WorkspaceContainerSummary::running).orElse(false);
            if (!running) {
                return Optional.empty();
            }
            workspaceContainerRuntime.pauseContainer(containerId.get());
            return containerId;
        } catch (WorkspaceContainerRuntimeException dockerFailure) {
            LOGGER.warn("Workspace {} not paused for git: {}", workspaceId, dockerFailure.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, WORKSPACE_BUSY_MESSAGE);
        }
    }

    private void unpause(String workspaceId, String containerId) {
        try {
            workspaceContainerRuntime.unpauseContainer(containerId);
        } catch (WorkspaceContainerRuntimeException dockerFailure) {
            // Next start-up continues it at the latest.
            LOGGER.error("Workspace {} container could not continue after git: {}", workspaceId, dockerFailure.getMessage());
        }
    }

    /**
     * Every folder on the way to each path must be a real folder (the last name may be a tracked link); a path ending
     * in "/" names a folder, which is checked too.
     */
    private static void requireNoLinkedFolders(Path workTreePath, Collection<String> checkedRelativePaths) {
        for (String relativePath : checkedRelativePaths) {
            Path current = workTreePath;
            String[] names = relativePath.split("/");
            int folderCount = relativePath.endsWith("/") ? names.length : names.length - 1;
            for (int index = 0; index < folderCount; index++) {
                current = current.resolve(names[index]);
                BasicFileAttributes attributes;
                try {
                    attributes = Files.readAttributes(current, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                } catch (NoSuchFileException missing) {
                    break; // nothing further down exists: git creates real folders there
                } catch (IOException unreadable) {
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, WORKSPACE_BUSY_MESSAGE);
                }
                if (attributes.isSymbolicLink()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, LINK_IN_PATH_MESSAGE);
                }
            }
        }
    }
}
