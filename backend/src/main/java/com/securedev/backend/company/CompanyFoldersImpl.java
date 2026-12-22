package com.securedev.backend.company;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;

@Component
public class CompanyFoldersImpl implements CompanyFolders {

    private static final Set<String> KINDS = Set.of(WORKSPACES, GIT_WORKSPACE_STORES, GIT_MIRRORS, WORKSPACE_CACHES,
            SERVICE_DATA);

    private final Path dataRootDirectory;
    private final CompanyContext companyContext;

    public CompanyFoldersImpl(@Value("${securedev.storage.data-root-directory}") String dataRootDirectory,
                              CompanyContext companyContext) {
        this.dataRootDirectory = Paths.get(dataRootDirectory).toAbsolutePath().normalize();
        this.companyContext = companyContext;
    }

    @Override
    public Path folderOf(Long companyId, String kind) {
        if (companyId == null || companyId <= 0 || !KINDS.contains(kind)) {
            throw new IllegalArgumentException("Invalid company folder");
        }
        return dataRootDirectory.resolve(String.valueOf(companyId)).resolve(kind);
    }

    @Override
    public Path currentCompanyFolderOf(String kind) {
        return folderOf(companyContext.requireCompanyId(), kind);
    }

    @Override
    public Path dataRootDirectory() {
        return dataRootDirectory;
    }

    @Override
    public boolean isInsideAnyGitFolder(Path path) {
        Path normalizedPath = path.toAbsolutePath().normalize();
        Path root = dataRootDirectory;
        if (!normalizedPath.startsWith(root)) {
            // A real path (links resolved) is compared with the real data root.
            try {
                root = Files.exists(dataRootDirectory) ? dataRootDirectory.toRealPath() : dataRootDirectory;
            } catch (IOException unreadableRoot) {
                return true;
            }
            if (!normalizedPath.startsWith(root)) {
                return false;
            }
        }
        Path relativePath = root.relativize(normalizedPath);
        if (relativePath.getNameCount() < 2) {
            // The data root or a company folder: mounting it would expose the git folders inside.
            return true;
        }
        String kind = relativePath.getName(1).toString();
        return kind.equals(GIT_WORKSPACE_STORES) || kind.equals(GIT_MIRRORS);
    }
}
