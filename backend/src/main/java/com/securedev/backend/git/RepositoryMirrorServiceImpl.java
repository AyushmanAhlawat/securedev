package com.securedev.backend.git;

import com.securedev.backend.company.CompanyFolders;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class RepositoryMirrorServiceImpl implements RepositoryMirrorService {

    private static final Duration GIT_NETWORK_TIMEOUT = Duration.ofMinutes(5);
    private static final Duration GIT_LOCAL_READ_TIMEOUT = Duration.ofSeconds(30);
    private static final int MAX_CHANGED_PATHS = 5_000;
    private static final Pattern COMMIT_ID_PATTERN = Pattern.compile("^[0-9a-f]{40}$");
    private static final String ZERO_COMMIT_ID = "0".repeat(40);
    private static final Pattern MIRROR_BRANCH_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9._/-]{1,255}$");
    /** One name, root level only: no "/", so never a path into the tree. */
    private static final Pattern ROOT_FILE_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,100}$");
    private static final Pattern RELATIVE_FILE_PATH_PATTERN =
            Pattern.compile("^[A-Za-z0-9._-]{1,100}(/[A-Za-z0-9._-]{1,100}){0,9}$");
    /** ls-tree line: "&lt;mode&gt; &lt;type&gt; &lt;sha&gt;\t&lt;name&gt;". Regular files only (100644 / 100755). */
    private static final Pattern REGULAR_FILE_TREE_ENTRY_PATTERN = Pattern.compile("^100(644|755) blob ([0-9a-f]{40,64})\t");

    /** Feature O1: the current company's mirror folder (data/&lt;companyId&gt;/git-mirrors), or a fixed one in tests. */
    private final Supplier<Path> mirrorRootDirectory;
    private final Duration mirrorRefreshInterval;
    /** "https://github.com/" in production; a local folder URL in tests. */
    private final String remoteUrlPrefix;

    /** One lock per project: two workers never clone or fetch the same mirror at once. */
    private final Map<Long, ReentrantLock> repositoryMirrorLocks = new ConcurrentHashMap<>();

    @Autowired
    public RepositoryMirrorServiceImpl(GitPerformanceProperties gitPerformanceProperties, CompanyFolders companyFolders) {
        this(() -> companyFolders.currentCompanyFolderOf(CompanyFolders.GIT_MIRRORS),
                gitPerformanceProperties.mirrorRefreshInterval(), GitCommandRunner.GITHUB_HTTPS_URL_PREFIX);
    }

    /** For tests: lets a local bare repo stand in for GitHub. */
    RepositoryMirrorServiceImpl(Path mirrorRootDirectory, Duration mirrorRefreshInterval, String remoteUrlPrefix) {
        this(() -> mirrorRootDirectory.toAbsolutePath().normalize(), mirrorRefreshInterval, remoteUrlPrefix);
    }

    private RepositoryMirrorServiceImpl(Supplier<Path> mirrorRootDirectory, Duration mirrorRefreshInterval,
                                        String remoteUrlPrefix) {
        this.mirrorRootDirectory = mirrorRootDirectory;
        this.mirrorRefreshInterval = mirrorRefreshInterval;
        this.remoteUrlPrefix = remoteUrlPrefix;
    }

    @Override
    public Path ensureFreshRepositoryMirror(Long sharedProjectId, String githubRepoFullName,
                                            String repositoryAccessToken) {
        Path repositoryMirrorPath = toRepositoryMirrorPath(sharedProjectId);
        ReentrantLock repositoryMirrorLock = lockFor(sharedProjectId);

        repositoryMirrorLock.lock();
        try {
            if (!Files.isDirectory(repositoryMirrorPath)) {
                createRepositoryMirror(repositoryMirrorPath, githubRepoFullName, repositoryAccessToken);
            } else if (isStale(repositoryMirrorPath)) {
                fetchRepositoryMirror(repositoryMirrorPath, githubRepoFullName, repositoryAccessToken);
            }
            return repositoryMirrorPath;
        } finally {
            repositoryMirrorLock.unlock();
        }
    }

    @Override
    public boolean refreshRepositoryMirror(Long sharedProjectId, String githubRepoFullName,
                                           String repositoryAccessToken) {
        Path repositoryMirrorPath = toRepositoryMirrorPath(sharedProjectId);
        ReentrantLock repositoryMirrorLock = lockFor(sharedProjectId);

        repositoryMirrorLock.lock();
        try {
            if (!Files.isDirectory(repositoryMirrorPath)) {
                return false;
            }
            fetchRepositoryMirror(repositoryMirrorPath, githubRepoFullName, repositoryAccessToken);
            return true;
        } finally {
            repositoryMirrorLock.unlock();
        }
    }

    @Override
    public boolean hasRepositoryMirror(Long sharedProjectId) {
        return Files.isDirectory(toRepositoryMirrorPath(sharedProjectId));
    }

    @Override
    public Optional<Path> findRepositoryMirrorPath(Long sharedProjectId) {
        Path repositoryMirrorPath = toRepositoryMirrorPath(sharedProjectId);
        return Files.isDirectory(repositoryMirrorPath) ? Optional.of(repositoryMirrorPath) : Optional.empty();
    }

    @Override
    public boolean containsCommit(Long sharedProjectId, String commitId) {
        if (commitId == null || !COMMIT_ID_PATTERN.matcher(commitId).matches() || ZERO_COMMIT_ID.equals(commitId)) {
            return false;
        }
        Optional<Path> repositoryMirrorPath = findRepositoryMirrorPath(sharedProjectId);
        if (repositoryMirrorPath.isEmpty()) {
            return false;
        }
        try {
            runLocalMirrorGit(repositoryMirrorPath.get(), "cat-file", "-e", commitId + "^{commit}");
            return true;
        } catch (IllegalStateException notThere) {
            return false;
        }
    }

    @Override
    public GitChangedPathNames listChangedPathsBetween(Long sharedProjectId, String fromCommitId, String toCommitId) {
        requireCommitRange(fromCommitId, toCommitId);
        Path repositoryMirrorPath = findRepositoryMirrorPath(sharedProjectId)
                .orElseThrow(() -> new IllegalStateException("No mirror for this project"));
        String nulSeparatedPaths = ZERO_COMMIT_ID.equals(fromCommitId)
                ? runLocalMirrorGit(repositoryMirrorPath, "ls-tree", "-r", "-z", "--name-only", toCommitId)
                : runLocalMirrorGit(repositoryMirrorPath, "diff", "--no-renames", "--name-only", "-z",
                        fromCommitId, toCommitId);
        List<String> changedPaths = new java.util.ArrayList<>();
        for (String changedPath : nulSeparatedPaths.split("\0")) {
            if (!changedPath.isEmpty()) {
                if (changedPaths.size() == MAX_CHANGED_PATHS) {
                    return new GitChangedPathNames(changedPaths, true);
                }
                changedPaths.add(changedPath);
            }
        }
        return new GitChangedPathNames(changedPaths, false);
    }

    @Override
    public int countCommitsBetween(Long sharedProjectId, String fromCommitId, String toCommitId) {
        requireCommitRange(fromCommitId, toCommitId);
        Path repositoryMirrorPath = findRepositoryMirrorPath(sharedProjectId)
                .orElseThrow(() -> new IllegalStateException("No mirror for this project"));
        String revisionRange = ZERO_COMMIT_ID.equals(fromCommitId) ? toCommitId : fromCommitId + ".." + toCommitId;
        return Integer.parseInt(runLocalMirrorGit(repositoryMirrorPath, "rev-list", "--count", revisionRange).strip());
    }

    private static void requireCommitRange(String fromCommitId, String toCommitId) {
        if (fromCommitId == null || toCommitId == null || !COMMIT_ID_PATTERN.matcher(fromCommitId).matches()
                || !COMMIT_ID_PATTERN.matcher(toCommitId).matches() || ZERO_COMMIT_ID.equals(toCommitId)) {
            throw new IllegalArgumentException("Invalid commit id");
        }
    }

    @Override
    public Optional<String> readRootFileAtBranch(Long sharedProjectId, String branchName, String fileName,
                                                 int maxBytes) {
        Optional<String> blobId = findRegularRootFileBlobId(sharedProjectId, branchName, fileName);
        if (blobId.isEmpty()) {
            return Optional.empty();
        }
        Path repositoryMirrorPath = toRepositoryMirrorPath(sharedProjectId);
        return Optional.of(readBlobWithinLimit(repositoryMirrorPath, blobId.get(), maxBytes));
    }

    @Override
    public Optional<String> readFileAtBranch(Long sharedProjectId, String branchName, String relativePath,
                                             int maxBytes) {
        requireMirrorBranchName(branchName);
        if (!isSafeRelativeFilePath(relativePath)) {
            throw new IllegalArgumentException("Invalid file path");
        }
        Path repositoryMirrorPath = toRepositoryMirrorPath(sharedProjectId);
        if (!Files.isDirectory(repositoryMirrorPath)) {
            return Optional.empty();
        }
        // git trees never go through a link (mode 120000), so a linked folder on the way gives no entry.
        String treeEntry = runLocalMirrorGit(repositoryMirrorPath, "ls-tree", "refs/heads/" + branchName, "--", relativePath);
        Matcher regularFileEntry = REGULAR_FILE_TREE_ENTRY_PATTERN.matcher(treeEntry);
        if (!regularFileEntry.find()) {
            return Optional.empty();
        }
        return Optional.of(readBlobWithinLimit(repositoryMirrorPath, regularFileEntry.group(2), maxBytes));
    }

    private static boolean isSafeRelativeFilePath(String relativePath) {
        if (relativePath == null || !RELATIVE_FILE_PATH_PATTERN.matcher(relativePath).matches()) {
            return false;
        }
        for (String segment : relativePath.split("/")) {
            if (segment.equals(".") || segment.equals("..") || segment.startsWith("-") || segment.equalsIgnoreCase(".git")) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean hasRegularRootFileAtBranch(Long sharedProjectId, String branchName, String fileName) {
        return findRegularRootFileBlobId(sharedProjectId, branchName, fileName).isPresent();
    }

    /** ls-tree of one root name; only regular files (100644 / 100755) count. */
    private Optional<String> findRegularRootFileBlobId(Long sharedProjectId, String branchName, String fileName) {
        requireMirrorBranchName(branchName);
        if (fileName == null || !ROOT_FILE_NAME_PATTERN.matcher(fileName).matches() || fileName.startsWith("..")) {
            throw new IllegalArgumentException("Invalid file name");
        }
        Path repositoryMirrorPath = toRepositoryMirrorPath(sharedProjectId);
        if (!Files.isDirectory(repositoryMirrorPath)) {
            return Optional.empty();
        }
        String treeEntry = runLocalMirrorGit(repositoryMirrorPath, "ls-tree", "refs/heads/" + branchName, "--", fileName);
        Matcher regularFileEntry = REGULAR_FILE_TREE_ENTRY_PATTERN.matcher(treeEntry);
        return regularFileEntry.find() ? Optional.of(regularFileEntry.group(2)) : Optional.empty();
    }

    private static String readBlobWithinLimit(Path repositoryMirrorPath, String blobId, int maxBytes) {
        long blobSizeBytes = Long.parseLong(runLocalMirrorGit(repositoryMirrorPath, "cat-file", "-s", blobId).trim());
        if (blobSizeBytes > maxBytes) {
            throw new IllegalStateException("File is larger than the limit");
        }
        return runLocalMirrorGit(repositoryMirrorPath, "cat-file", "blob", blobId);
    }

    private static void requireMirrorBranchName(String branchName) {
        if (branchName == null || !MIRROR_BRANCH_NAME_PATTERN.matcher(branchName).matches()
                || branchName.contains("..") || branchName.startsWith("-")) {
            throw new IllegalArgumentException("Invalid branch name");
        }
    }

    /** Read-only git on the mirror, no token, no network. */
    private static String runLocalMirrorGit(Path repositoryMirrorPath, String... gitArguments) {
        List<String> gitCommand = new java.util.ArrayList<>(List.of("git", "-C", repositoryMirrorPath.toString()));
        gitCommand.addAll(List.of(gitArguments));
        return GitCommandRunner.runGitCommandForOutput(gitCommand, null, Map.of(), GIT_LOCAL_READ_TIMEOUT,
                "git " + gitArguments[0] + " on a mirror").standardOutput();
    }

    /** Name comes from the numeric id only, so the repo name can never steer the path. */
    private Path toRepositoryMirrorPath(Long sharedProjectId) {
        return mirrorRootDirectory.get().resolve(sharedProjectId + ".git");
    }

    private ReentrantLock lockFor(Long sharedProjectId) {
        return repositoryMirrorLocks.computeIfAbsent(sharedProjectId, id -> new ReentrantLock());
    }

    private static void fetchRepositoryMirror(Path repositoryMirrorPath, String githubRepoFullName,
                                              String repositoryAccessToken) {
        GitCommandRunner.runGitCommand(
                List.of("git", "-C", repositoryMirrorPath.toString(), "fetch", "--prune", "origin"),
                repositoryAccessToken, GIT_NETWORK_TIMEOUT, "git fetch for " + githubRepoFullName);
    }

    /** Clone into a temp folder, then move: a half-finished clone is never used as the mirror. */
    private void createRepositoryMirror(Path repositoryMirrorPath, String githubRepoFullName,
                                        String repositoryAccessToken) {
        Path temporaryMirrorPath = repositoryMirrorPath.resolveSibling(
                repositoryMirrorPath.getFileName() + ".tmp-" + UUID.randomUUID().toString().substring(0, 8));
        try {
            Files.createDirectories(mirrorRootDirectory.get());
            GitCommandRunner.runGitCommand(
                    List.of("git", "clone", "--mirror", "--",
                            remoteUrlPrefix + githubRepoFullName + ".git", temporaryMirrorPath.toString()),
                    repositoryAccessToken, GIT_NETWORK_TIMEOUT, "git clone --mirror for " + githubRepoFullName);
            requireNoCredentialsInConfig(temporaryMirrorPath, repositoryAccessToken);
            Files.move(temporaryMirrorPath, repositoryMirrorPath, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ioException) {
            deleteDirectoryQuietly(temporaryMirrorPath);
            throw new IllegalStateException("Could not create the mirror for " + githubRepoFullName, ioException);
        } catch (RuntimeException gitException) {
            deleteDirectoryQuietly(temporaryMirrorPath);
            throw gitException;
        }
    }

    /** Last refresh = newest of FETCH_HEAD (written by fetch) and the mirror folder (clone time). */
    private boolean isStale(Path repositoryMirrorPath) {
        try {
            Instant lastRefreshedAt = Files.getLastModifiedTime(repositoryMirrorPath).toInstant();
            Path fetchHeadPath = repositoryMirrorPath.resolve("FETCH_HEAD");
            if (Files.exists(fetchHeadPath)) {
                Instant lastFetchedAt = Files.getLastModifiedTime(fetchHeadPath).toInstant();
                if (lastFetchedAt.isAfter(lastRefreshedAt)) {
                    lastRefreshedAt = lastFetchedAt;
                }
            }
            return !Instant.now().isBefore(lastRefreshedAt.plus(mirrorRefreshInterval));
        } catch (IOException ioException) {
            return true; // can't tell: fetch to be safe
        }
    }

    /** Defence in depth: the token must never end up in the mirror's config. */
    private static void requireNoCredentialsInConfig(Path repositoryMirrorPath, String repositoryAccessToken)
            throws IOException {
        String mirrorConfig = Files.readString(repositoryMirrorPath.resolve("config"), StandardCharsets.UTF_8);
        boolean hasCredentials = mirrorConfig.toLowerCase(Locale.ROOT).contains("extraheader")
                || (repositoryAccessToken != null && mirrorConfig.contains(repositoryAccessToken));
        if (hasCredentials) {
            throw new IllegalStateException("Mirror config contains credentials; mirror discarded");
        }
    }

    private static void deleteDirectoryQuietly(Path directoryPath) {
        try {
            FileSystemUtils.deleteRecursively(directoryPath);
        } catch (IOException ignored) {
            // best effort cleanup
        }
    }
}
