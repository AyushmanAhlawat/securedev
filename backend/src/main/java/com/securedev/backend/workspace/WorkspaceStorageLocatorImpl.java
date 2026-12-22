package com.securedev.backend.workspace;

import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.git.WorkspaceGitLocation;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

@Component
public class WorkspaceStorageLocatorImpl implements WorkspaceStorageLocator {

    /** "ws-" + letters/digits/dashes: can never contain "/", "..", or a drive letter. */
    private static final Pattern WORKSPACE_ID_PATTERN = Pattern.compile("^ws-[A-Za-z0-9-]{1,36}$");
    private static final String GIT_STORE_SUFFIX = ".git";

    private final CompanyFolders companyFolders;

    /** Feature O1: in the current company's folders (data/&lt;companyId&gt;/workspaces, …/git-workspace-stores). */
    public WorkspaceStorageLocatorImpl(CompanyFolders companyFolders) {
        this.companyFolders = companyFolders;
    }

    @Override
    public Path workTreePathOf(String workspaceId) {
        return workspaceRoot().resolve(requireValidWorkspaceId(workspaceId));
    }

    @Override
    public Path gitStorePathOf(String workspaceId) {
        return gitStoreRoot().resolve(requireValidWorkspaceId(workspaceId) + GIT_STORE_SUFFIX);
    }

    @Override
    public WorkspaceGitLocation gitLocationOf(String workspaceId, Path workTreePath) {
        return new WorkspaceGitLocation(gitStorePathOf(workspaceId), workTreePath);
    }

    @Override
    public boolean isInsideWorkspaceRoot(Path path) {
        return isStrictlyInside(workspaceRoot(), path);
    }

    @Override
    public boolean isInsideGitStoreRoot(Path path) {
        return isStrictlyInside(gitStoreRoot(), path);
    }

    private Path workspaceRoot() {
        return companyFolders.currentCompanyFolderOf(CompanyFolders.WORKSPACES);
    }

    private Path gitStoreRoot() {
        return companyFolders.currentCompanyFolderOf(CompanyFolders.GIT_WORKSPACE_STORES);
    }

    /** Checks the normalized path and, if it exists, its real path too (a symlink can't point outside). */
    private static boolean isStrictlyInside(Path rootDirectory, Path path) {
        Path normalizedPath = path.toAbsolutePath().normalize();
        if (normalizedPath.equals(rootDirectory) || !normalizedPath.startsWith(rootDirectory)) {
            return false;
        }
        if (!Files.exists(normalizedPath)) {
            return true;
        }
        try {
            Path realRootDirectory = rootDirectory.toRealPath();
            Path realPath = normalizedPath.toRealPath();
            return !realPath.equals(realRootDirectory) && realPath.startsWith(realRootDirectory);
        } catch (IOException ioException) {
            return false;
        }
    }

    private static String requireValidWorkspaceId(String workspaceId) {
        if (workspaceId == null || !WORKSPACE_ID_PATTERN.matcher(workspaceId).matches()) {
            throw new IllegalArgumentException("Invalid workspace id");
        }
        return workspaceId;
    }
}
