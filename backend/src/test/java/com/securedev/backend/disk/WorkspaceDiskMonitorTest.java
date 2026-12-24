package com.securedev.backend.disk;

import com.securedev.backend.alert.AlertService;
import com.securedev.backend.alert.AlertType;
import com.securedev.backend.company.CompanyFoldersImpl;
import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.deploy.HostCommandRunner;
import com.securedev.backend.workspace.WorkspaceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.util.FileSystemUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** J5.1: sizes per workspace (work tree + cache) and per service folder; an alert at 80 %, refusals over the limit. */
class WorkspaceDiskMonitorTest {

    private Path dataRoot;
    private final Map<String, Long> kibibytesByFolder = new HashMap<>();
    private final AlertService alertService = mock(AlertService.class);
    private final WorkspaceRepository workspaceRepository = mock(WorkspaceRepository.class);
    private WorkspaceDiskMonitorImpl monitor;

    @BeforeEach
    void folders() throws IOException {
        dataRoot = Files.createTempDirectory("securedev-disk").toRealPath();
        for (String folder : List.of("1/workspaces/ws-aaaa1111", "1/workspace-caches/ws-aaaa1111", "1/service-data/ws-aaaa1111/mongo",
                "1/workspaces/ws-bbbb2222", "2/workspaces/ws-aaaa1111", "1/workspaces/not-a-workspace")) {
            Files.createDirectories(dataRoot.resolve(folder));
        }
        HostCommandRunner du = (command, timeout) -> {
            assertEquals(List.of("du", "-sk"), command.subList(0, 2));
            Long kibibytes = kibibytesByFolder.getOrDefault(dataRoot.relativize(Path.of(command.get(2))).toString(), 4L);
            return new HostCommandRunner.HostCommandResult(0, kibibytes + "\t" + command.get(2) + "\n");
        };
        when(workspaceRepository.findByCompanyIdAndWorkspaceId(anyLong(), anyString())).thenReturn(Optional.empty());
        monitor = new WorkspaceDiskMonitorImpl(new DiskLimitProperties(DataSize.ofMegabytes(100), DataSize.ofMegabytes(10), 80,
                Duration.ofMinutes(10)), new CompanyFoldersImpl(dataRoot.toString(), TestCompanies.fixedContext(1L)), du,
                workspaceRepository, alertService, TestCompanies.fixedContext(1L));
    }

    @AfterEach
    void cleanUp() throws IOException {
        FileSystemUtils.deleteRecursively(dataRoot);
    }

    @Test
    void theWorkTreeAndItsCacheCountTogetherAndOverTheLimitWritesAreRefused() {
        kibibytesByFolder.put("1/workspaces/ws-aaaa1111", 60L * 1024);
        kibibytesByFolder.put("1/workspace-caches/ws-aaaa1111", 30L * 1024);
        monitor.scan();
        assertDoesNotThrow(() -> monitor.requireRoomToWrite("ws-aaaa1111"), "90 % warns only");

        kibibytesByFolder.put("1/workspace-caches/ws-aaaa1111", 45L * 1024);
        monitor.scan();
        ResponseStatusException refused = assertThrows(ResponseStatusException.class, () -> monitor.requireRoomToWrite("ws-aaaa1111"));
        assertEquals(HttpStatus.INSUFFICIENT_STORAGE, refused.getStatusCode());
        assertEquals(WorkspaceDiskLimits.WORKSPACE_OVER_LIMIT_MESSAGE, refused.getReason());
        assertDoesNotThrow(() -> monitor.requireRoomToWrite("ws-bbbb2222"), "another workspace");

        kibibytesByFolder.put("1/workspaces/ws-aaaa1111", 10L * 1024);
        monitor.scan();
        assertDoesNotThrow(() -> monitor.requireRoomToWrite("ws-aaaa1111"), "allowed again once it shrank");
    }

    @Test
    void serviceDataHasItsOwnLimitAndCompaniesAreSeparate() {
        kibibytesByFolder.put("1/service-data/ws-aaaa1111/mongo", 11L * 1024);
        kibibytesByFolder.put("2/workspaces/ws-aaaa1111", 200L * 1024);
        monitor.scan();
        assertTrue(monitor.serviceDataOverLimit("ws-aaaa1111", "mongo"));
        assertFalse(monitor.serviceDataOverLimit("ws-aaaa1111", "redis"));
        assertDoesNotThrow(() -> monitor.requireRoomToWrite("ws-aaaa1111"), "company 2's workspace of the same id is over, not ours");
    }

    @Test
    void theUserIsAlertedOncePerLevelNotAtEveryScan() {
        com.securedev.backend.workspace.Workspace workspace = mock(com.securedev.backend.workspace.Workspace.class,
                org.mockito.Mockito.RETURNS_DEEP_STUBS);
        when(workspace.getWorkspaceUserAccount().getUserAccountId()).thenReturn(7L);
        when(workspace.getSharedProject().getSharedProjectId()).thenReturn(3L);
        when(workspaceRepository.findByCompanyIdAndWorkspaceId(1L, "ws-aaaa1111")).thenReturn(Optional.of(workspace));
        kibibytesByFolder.put("1/workspaces/ws-aaaa1111", 85L * 1024);
        monitor.scan();
        monitor.scan();
        verify(alertService, times(1)).raise(eq(1L), eq(AlertType.DISK_LIMIT), eq(List.of(7L)), eq(3L), anyString(),
                org.mockito.ArgumentMatchers.contains("80%"), anyString());
        kibibytesByFolder.put("1/workspaces/ws-aaaa1111", 101L * 1024);
        monitor.scan();
        verify(alertService, times(1)).raise(eq(1L), eq(AlertType.DISK_LIMIT), eq(List.of(7L)), eq(3L), anyString(),
                org.mockito.ArgumentMatchers.contains("over its disk limit"), anyString());
    }

    @Test
    void unreadableSizesNeverBlock() {
        WorkspaceDiskMonitorImpl broken = new WorkspaceDiskMonitorImpl(new DiskLimitProperties(DataSize.ofBytes(1), DataSize.ofBytes(1),
                80, Duration.ofMinutes(10)), new CompanyFoldersImpl(dataRoot.toString(), TestCompanies.fixedContext(1L)),
                (command, timeout) -> new HostCommandRunner.HostCommandResult(1, "du: Permission denied"),
                workspaceRepository, alertService, TestCompanies.fixedContext(1L));
        broken.scan();
        assertDoesNotThrow(() -> broken.requireRoomToWrite("ws-aaaa1111"));
        verify(alertService, never()).raise(anyLong(), any(), any(), any(), any(), any(), any());
    }
}
