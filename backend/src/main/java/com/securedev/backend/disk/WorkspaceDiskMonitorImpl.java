package com.securedev.backend.disk;

import com.securedev.backend.alert.AlertService;
import com.securedev.backend.alert.AlertType;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.deploy.HostCommandRunner;
import com.securedev.backend.workspace.WorkspaceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** J5.1: measures every workspace (work tree + cache) and service data folder; warns once, then refuses. */
@Component
public class WorkspaceDiskMonitorImpl implements WorkspaceDiskLimits {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceDiskMonitorImpl.class);
    private static final Pattern COMPANY_FOLDER = Pattern.compile("^[0-9]{1,18}$");
    private static final Pattern WORKSPACE_FOLDER = Pattern.compile("^ws-[a-z0-9]{4,40}$");
    private static final Pattern SERVICE_FOLDER = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");
    private static final Duration DU_TIMEOUT = Duration.ofMinutes(2);

    enum Level { OK, WARN, OVER }

    private final DiskLimitProperties diskLimitProperties;
    private final CompanyFolders companyFolders;
    private final HostCommandRunner hostCommandRunner;
    private final WorkspaceRepository workspaceRepository;
    private final AlertService alertService;
    private final CompanyContext companyContext;
    /** "companyId/workspaceId" and "companyId/workspaceId/alias" → the level of the last scan. */
    private final Map<String, Level> levels = new ConcurrentHashMap<>();

    public WorkspaceDiskMonitorImpl(DiskLimitProperties diskLimitProperties, CompanyFolders companyFolders,
                                    HostCommandRunner hostCommandRunner, WorkspaceRepository workspaceRepository,
                                    AlertService alertService, CompanyContext companyContext) {
        this.diskLimitProperties = diskLimitProperties;
        this.companyFolders = companyFolders;
        this.hostCommandRunner = hostCommandRunner;
        this.workspaceRepository = workspaceRepository;
        this.alertService = alertService;
        this.companyContext = companyContext;
    }

    @Override
    public void requireRoomToWrite(String workspaceId) {
        if (levels.get(companyContext.requireCompanyId() + "/" + workspaceId) == Level.OVER) {
            throw new ResponseStatusException(HttpStatus.INSUFFICIENT_STORAGE, WORKSPACE_OVER_LIMIT_MESSAGE);
        }
    }

    @Override
    public boolean serviceDataOverLimit(String workspaceId, String serviceAlias) {
        return levels.get(companyContext.requireCompanyId() + "/" + workspaceId + "/" + serviceAlias) == Level.OVER;
    }

    @Scheduled(fixedDelayString = "${securedev.disk.scan-interval:10m}", initialDelayString = "${securedev.disk.scan-interval:10m}")
    public void scan() {
        Set<String> seen = ConcurrentHashMap.newKeySet();
        for (Path companyFolder : children(companyFolders.dataRootDirectory(), COMPANY_FOLDER)) {
            Long companyId = Long.valueOf(companyFolder.getFileName().toString());
            for (Path workspace : children(companyFolder.resolve("workspaces"), WORKSPACE_FOLDER)) {
                String workspaceId = workspace.getFileName().toString();
                long bytes = sizeOf(workspace) + sizeOf(companyFolder.resolve("workspace-caches").resolve(workspaceId));
                update(companyId, workspaceId, companyId + "/" + workspaceId, bytes,
                        diskLimitProperties.workspaceLimit().toBytes(), "The workspace");
                seen.add(companyId + "/" + workspaceId);
            }
            for (Path workspace : children(companyFolder.resolve("service-data"), WORKSPACE_FOLDER)) {
                String workspaceId = workspace.getFileName().toString();
                for (Path service : children(workspace, SERVICE_FOLDER)) {
                    String key = companyId + "/" + workspaceId + "/" + service.getFileName();
                    update(companyId, workspaceId, key, sizeOf(service), diskLimitProperties.serviceDataLimit().toBytes(),
                            "The service " + service.getFileName());
                    seen.add(key);
                }
            }
        }
        levels.keySet().retainAll(seen); // deleted workspaces
    }

    private void update(Long companyId, String workspaceId, String key, long bytes, long limit, String what) {
        Level level = bytes >= limit ? Level.OVER
                : bytes * 100 >= limit * diskLimitProperties.warnPercent() ? Level.WARN : Level.OK;
        Level previous = levels.put(key, level);
        if (level == Level.OK || level == previous || (level == Level.WARN && previous == Level.OVER)) {
            return;
        }
        long megabytes = bytes / (1024 * 1024);
        LOGGER.warn("Workspace {}: {} uses {} MB ({} of its limit)", workspaceId, what.startsWith("The service")
                ? "a service" : "the work tree", megabytes, level == Level.OVER ? "over" : diskLimitProperties.warnPercent() + "%");
        notifyUser(companyId, workspaceId, level == Level.OVER
                ? what + " is over its disk limit: saving files, setup and starting services are refused until it shrinks."
                : what + " uses " + diskLimitProperties.warnPercent() + "% of its disk limit.");
    }

    private void notifyUser(Long companyId, String workspaceId, String body) {
        try {
            companyContext.runAs(companyId, () -> workspaceRepository.findByCompanyIdAndWorkspaceId(companyId, workspaceId)
                    .ifPresent(workspace -> alertService.raise(companyId, AlertType.DISK_LIMIT,
                            List.of(workspace.getWorkspaceUserAccount().getUserAccountId()),
                            workspace.getSharedProject().getSharedProjectId(), "Disk space", body,
                            "/workspace/" + workspace.getSharedProject().getSharedProjectId())));
        } catch (RuntimeException alertFailure) {
            LOGGER.warn("Workspace {}: disk alert not stored ({})", workspaceId, alertFailure.getClass().getSimpleName());
        }
    }

    /** du -sk: disk blocks in KiB, links not followed; 0 when missing or unreadable (never blocks writes by mistake). */
    long sizeOf(Path folder) {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            return 0;
        }
        HostCommandRunner.HostCommandResult result = hostCommandRunner.run(List.of("du", "-sk", folder.toString()), DU_TIMEOUT);
        String firstField = result.output().strip().split("\\s+", 2)[0];
        if (!firstField.matches("^[0-9]{1,15}$")) {
            return 0;
        }
        return Long.parseLong(firstField) * 1024;
    }

    private static List<Path> children(Path folder, Pattern namePattern) {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(folder)) {
            return entries.filter(entry -> namePattern.matcher(entry.getFileName().toString()).matches())
                    .filter(entry -> Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
        } catch (IOException unreadable) {
            return List.of();
        }
    }
}
