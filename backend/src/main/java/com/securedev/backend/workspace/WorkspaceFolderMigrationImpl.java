package com.securedev.backend.workspace;

import com.securedev.backend.company.Company;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.company.CompanyRepository;
import com.securedev.backend.git.GitPerformanceProperties;
import com.securedev.backend.projectservices.ProjectServicesProperties;
import com.securedev.backend.projectservices.WorkspaceServicesRunner;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.terminal.WorkspaceContainerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * An ApplicationRunner: runs before the ApplicationReadyEvent jobs (git store migration, recovery). A half-moved
 * state stops start-up with a clear message instead of guessing.
 */
@Service
public class WorkspaceFolderMigrationImpl implements WorkspaceFolderMigration, ApplicationRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceFolderMigrationImpl.class);
    /** V3__companies_and_tenant_scoping.sql puts the data from before Feature O into this company. */
    static final String MIGRATED_COMPANY_SLUG = "dm-infotech";
    static final String MOVED_REASON = "removed (workspace folders moved to the company folder)";

    private final boolean enabled;
    private final Map<String, Path> legacyRootsByKind;
    private final CompanyRepository companyRepository;
    private final WorkspaceRepository workspaceRepository;
    private final CompanyFolders companyFolders;
    private final CompanyContext companyContext;
    private final WorkspaceContainerService workspaceContainerService;
    private final WorkspaceServicesRunner workspaceServicesRunner;
    private final TransactionTemplate transactionTemplate;

    public WorkspaceFolderMigrationImpl(@Value("${securedev.storage.legacy-folder-migration}") boolean enabled,
                                        GitPerformanceProperties gitPerformanceProperties,
                                        WorkspaceRuntimeProperties workspaceRuntimeProperties,
                                        ProjectServicesProperties projectServicesProperties,
                                        CompanyRepository companyRepository,
                                        WorkspaceRepository workspaceRepository,
                                        CompanyFolders companyFolders,
                                        CompanyContext companyContext,
                                        WorkspaceContainerService workspaceContainerService,
                                        WorkspaceServicesRunner workspaceServicesRunner,
                                        PlatformTransactionManager platformTransactionManager) {
        this.enabled = enabled;
        Map<String, Path> legacyRoots = new LinkedHashMap<>();
        legacyRoots.put(CompanyFolders.WORKSPACES, absolute(gitPerformanceProperties.workspaceRootDirectory()));
        legacyRoots.put(CompanyFolders.GIT_WORKSPACE_STORES,
                absolute(gitPerformanceProperties.workspaceStoreRootDirectory()));
        legacyRoots.put(CompanyFolders.GIT_MIRRORS, absolute(gitPerformanceProperties.mirrorRootDirectory()));
        legacyRoots.put(CompanyFolders.WORKSPACE_CACHES,
                absolute(workspaceRuntimeProperties.workspaceCacheRootDirectory()));
        legacyRoots.put(CompanyFolders.SERVICE_DATA, absolute(projectServicesProperties.serviceDataRootDirectory()));
        this.legacyRootsByKind = Map.copyOf(legacyRoots);
        this.companyRepository = companyRepository;
        this.workspaceRepository = workspaceRepository;
        this.companyFolders = companyFolders;
        this.companyContext = companyContext;
        this.workspaceContainerService = workspaceContainerService;
        this.workspaceServicesRunner = workspaceServicesRunner;
        this.transactionTemplate = new TransactionTemplate(platformTransactionManager);
    }

    @Override
    public void run(ApplicationArguments applicationArguments) {
        if (enabled) {
            moveLegacyFoldersIntoCompanyFolder();
        }
    }

    @Override
    public int moveLegacyFoldersIntoCompanyFolder() {
        Optional<Company> migratedCompany = companyRepository.findBySlug(MIGRATED_COMPANY_SLUG);
        if (migratedCompany.isEmpty()) {
            return 0;
        }
        Long companyId = migratedCompany.get().getCompanyId();
        return companyContext.callAs(companyId, () -> moveInto(companyId));
    }

    /**
     * Safe to run again: everything is checked before anything moves; each entry is one atomic rename (never a copy),
     * so an interrupted run leaves every entry either at the old root or in the company folder, and the next run
     * moves the rest. The workspace rows are always repaired from what is on disk.
     *
     * @throws IllegalStateException (start-up stops) when an entry is in BOTH places: a half-moved state to resolve by
     *                               hand (restore from the backup) — nothing is moved or overwritten then
     */
    private int moveInto(Long companyId) {
        Map<String, List<Path>> pendingByKind = new LinkedHashMap<>();
        for (Map.Entry<String, Path> legacyRoot : legacyRootsByKind.entrySet()) {
            Path companyFolder = companyFolders.folderOf(companyId, legacyRoot.getKey());
            List<Path> pending = entriesOf(legacyRoot.getValue());
            for (Path entry : pending) {
                if (Files.exists(companyFolder.resolve(entry.getFileName().toString()), LinkOption.NOFOLLOW_LINKS)) {
                    throw new IllegalStateException("Folder migration stopped: " + legacyRoot.getKey() + "/"
                            + entry.getFileName() + " exists both at the old root and in " + companyFolder
                            + "; nothing was moved. Restore the folders from the backup, or remove one copy by hand.");
                }
            }
            pendingByKind.put(legacyRoot.getKey(), pending);
        }
        int movedCount = 0;
        if (pendingByKind.values().stream().anyMatch(pending -> !pending.isEmpty())) {
            try {
                // Their mounts point at the old folders: removed first, created again (labelled) on next use.
                for (Workspace workspace : workspaceRepository.findAllByCompanyId(companyId)) {
                    workspaceServicesRunner.removeWorkspaceServices(workspace.getWorkspaceId());
                    workspaceContainerService.removeWorkspaceContainer(workspace.getWorkspaceId(), MOVED_REASON);
                }
            } catch (WorkspaceContainerRuntimeException dockerUnavailable) {
                throw new IllegalStateException("Folder migration stopped before moving anything: workspace "
                        + "containers could not be removed (" + dockerUnavailable.getMessage() + "). Start Docker and "
                        + "start SecureDev again.");
            }
            for (Map.Entry<String, List<Path>> pending : pendingByKind.entrySet()) {
                movedCount += moveEntries(pending.getValue(), companyFolders.folderOf(companyId, pending.getKey()));
            }
            LOGGER.info("Folder migration: {} folder(s) moved into the company folder of company {}", movedCount,
                    companyId);
        }
        repairWorkTreePaths(companyId);
        return movedCount;
    }

    /** A row still naming the old root points at its moved work tree; rows already right are left alone. */
    private void repairWorkTreePaths(Long companyId) {
        Path companyWorkspaceRoot = companyFolders.folderOf(companyId, CompanyFolders.WORKSPACES);
        transactionTemplate.executeWithoutResult(transactionStatus -> {
            for (Workspace workspace : workspaceRepository.findAllByCompanyId(companyId)) {
                Path movedWorkTree = companyWorkspaceRoot.resolve(workspace.getWorkspaceId());
                if (!movedWorkTree.toString().equals(workspace.getWorkspaceDirectoryPath())
                        && Files.isDirectory(movedWorkTree, LinkOption.NOFOLLOW_LINKS)) {
                    workspace.moveWorkTreeTo(movedWorkTree.toString());
                }
            }
        });
    }

    /** One atomic rename per entry (same disk); a failure stops start-up, the rest moves at the next start. */
    private static int moveEntries(List<Path> entries, Path companyFolder) {
        int movedCount = 0;
        try {
            Files.createDirectories(companyFolder);
            for (Path entry : entries) {
                Files.move(entry, companyFolder.resolve(entry.getFileName().toString()),
                        StandardCopyOption.ATOMIC_MOVE);
                movedCount++;
            }
        } catch (IOException moveFailure) {
            throw new IllegalStateException("Folder migration stopped after " + movedCount + " move(s) into "
                    + companyFolder + " (" + moveFailure.getClass().getSimpleName() + "); every entry is either at "
                    + "the old root or moved. Fix the cause and start SecureDev again to move the rest.", moveFailure);
        }
        return movedCount;
    }

    private static List<Path> entriesOf(Path legacyRoot) {
        if (!Files.isDirectory(legacyRoot, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(legacyRoot)) {
            // Finder's .DS_Store is no workspace data (and would look like a half-moved entry).
            return entries.filter(entry -> !entry.getFileName().toString().equals(".DS_Store")).sorted().toList();
        } catch (IOException unreadable) {
            throw new IllegalStateException("Folder migration stopped: " + legacyRoot + " cannot be read", unreadable);
        }
    }

    private static Path absolute(String folder) {
        return Paths.get(folder).toAbsolutePath().normalize();
    }
}
