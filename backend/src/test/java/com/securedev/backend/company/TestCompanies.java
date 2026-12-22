package com.securedev.backend.company;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** Feature O1 test helpers: companies for tenant rows, and company folders/contexts without Spring. */
public final class TestCompanies {

    private TestCompanies() {
    }

    /** A saved company with a unique slug (every user, project and workspace belongs to one). */
    public static Company create(CompanyRepository companyRepository) {
        return companyRepository.save(new Company("Test company", "test-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    /** Always this company (unit tests without a session). */
    public static CompanyContext fixedContext(Long companyId) {
        return new CompanyContext() {
            @Override
            public Long requireCompanyId() {
                return companyId;
            }

            @Override
            public <T> T callAs(Long otherCompanyId, Supplier<T> work) {
                return work.get();
            }

            @Override
            public Runnable inCurrentCompany(Runnable task) {
                return task;
            }
        };
    }

    /**
     * Company folders mapped onto a test's own temp layout (kind → folder, the same for every company); a kind not
     * given is a folder that does not exist.
     */
    public static CompanyFolders mappedFolders(Map<String, Path> foldersByKind) {
        Path unused = Path.of("/nonexistent-securedev-test-data");
        return new CompanyFolders() {
            @Override
            public Path folderOf(Long companyId, String kind) {
                return foldersByKind.getOrDefault(kind, unused.resolve(kind)).toAbsolutePath().normalize();
            }

            @Override
            public Path currentCompanyFolderOf(String kind) {
                return folderOf(1L, kind);
            }

            @Override
            public Path dataRootDirectory() {
                return unused;
            }

            @Override
            public boolean isInsideAnyGitFolder(Path path) {
                return java.util.stream.Stream.of(GIT_WORKSPACE_STORES, GIT_MIRRORS)
                        .map(foldersByKind::get).filter(java.util.Objects::nonNull)
                        .anyMatch(gitFolder -> path.toAbsolutePath().normalize()
                                .startsWith(gitFolder.toAbsolutePath().normalize()));
            }
        };
    }

    /** The workspace and cache roots of these runtime properties, as company folders. */
    public static CompanyFolders runtimeFolders(com.securedev.backend.runtime.WorkspaceRuntimeProperties properties) {
        return mappedFolders(Map.of(
                CompanyFolders.WORKSPACES, Path.of(properties.workspaceRootDirectory()),
                CompanyFolders.WORKSPACE_CACHES, Path.of(properties.workspaceCacheRootDirectory())));
    }

    /** data/&lt;companyId&gt;/… under the given root, for the given company. */
    public static CompanyFolders folders(Path dataRoot, Long companyId) {
        return new CompanyFoldersImpl(dataRoot.toString(), fixedContext(companyId));
    }
}
