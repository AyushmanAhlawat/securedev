package com.securedev.backend.git;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

@Service
public class WorkspaceGitServiceImpl implements WorkspaceGitService {

    private static final Duration GIT_LOCAL_CLONE_TIMEOUT = Duration.ofMinutes(2);
    private static final Duration GIT_LOCAL_COMMAND_TIMEOUT = Duration.ofMinutes(1);
    private static final Duration GIT_NETWORK_TIMEOUT = Duration.ofMinutes(5);
    private static final String GIT_DIRECTORY_NAME = ".git";
    private static final int MAX_INCOMING_CHANGED_PATHS = 5_000;
    /** A folder named node_modules at any depth. */
    static final String DEPENDENCY_FOLDER_EXCLUDE_PATTERN = "node_modules/";
    private static final Pattern DEFAULT_BRANCH_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9._/-]{1,255}$");
    private static final Pattern UPSTREAM_REF_PATTERN = Pattern.compile("^refs/remotes/origin/[A-Za-z0-9._/-]{1,255}$");

    /** SecureDev is the committer; the member is the author. */
    private static final Map<String, String> SECUREDEV_COMMITTER_ENVIRONMENT = Map.of(
            "GIT_COMMITTER_NAME", "SecureDev",
            "GIT_COMMITTER_EMAIL", "securedev@users.noreply.github.com");

    /** "https://github.com/" in production; a local folder URL in tests. */
    private final String remoteUrlPrefix;

    public WorkspaceGitServiceImpl() {
        this(GitCommandRunner.GITHUB_HTTPS_URL_PREFIX);
    }

    /** For tests: lets a local bare repo stand in for GitHub. */
    WorkspaceGitServiceImpl(String remoteUrlPrefix) {
        this.remoteUrlPrefix = remoteUrlPrefix;
    }

    @Override
    public void cloneWorkspaceFromMirror(Path repositoryMirrorPath, String branchName, String githubRepoFullName,
                                         WorkspaceGitLocation workspaceGitLocation, String sparseFolderPath,
                                         List<String> sparseRootFileNames) {
        Path workTreePath = workspaceGitLocation.workTreePath();
        createParentDirectory(workspaceGitLocation.gitStorePath());
        // Local disk only (git hard-links objects): fast, and no token involved. --filter is not used:
        // git ignores it for local clones, and later blob fetches would go to GitHub without a token.
        GitCommandRunner.runGitCommand(
                List.of("git", "clone", "--no-checkout",
                        "--separate-git-dir=" + workspaceGitLocation.gitStorePath(),
                        "--branch", branchName, "--single-branch",
                        "--", repositoryMirrorPath.toString(), workTreePath.toString()),
                null, GIT_LOCAL_CLONE_TIMEOUT, "git clone from mirror for " + githubRepoFullName);
        deleteGitPointerFile(workTreePath);
        // origin would point at the server's mirror folder; show the real GitHub repo instead.
        runLocalGit(workspaceGitLocation, "git remote set-url for " + githubRepoFullName,
                "remote", "set-url", "origin", GitCommandRunner.GITHUB_HTTPS_URL_PREFIX + githubRepoFullName + ".git");
        excludeDependencyFolders(workspaceGitLocation);
        if (sparseFolderPath != null) {
            setSparsePatterns(workspaceGitLocation, sparseFolderPath, sparseRootFileNames);
        }
        runLocalGit(workspaceGitLocation, "git checkout for " + githubRepoFullName, "checkout", "-q");
        requireNoGitEntryInWorkTree(workTreePath);
    }

    @Override
    public void applySparseCheckout(WorkspaceGitLocation workspaceGitLocation, String sparseFolderPath,
                                    List<String> sparseRootFileNames) {
        setSparsePatterns(workspaceGitLocation, sparseFolderPath, sparseRootFileNames);
        requireNoGitEntryInWorkTree(workspaceGitLocation.workTreePath());
    }

    /** Non-cone patterns on purpose: cone mode would also write every top-level file to disk. */
    private static void setSparsePatterns(WorkspaceGitLocation workspaceGitLocation, String sparseFolderPath,
                                          List<String> sparseRootFileNames) {
        List<String> sparseCheckoutArguments = new ArrayList<>(List.of("sparse-checkout", "set", "--no-cone", "--",
                toSparseCheckoutPattern(sparseFolderPath)));
        sparseRootFileNames.forEach(rootFileName -> sparseCheckoutArguments.add(toSparseRootFilePattern(rootFileName)));
        runLocalGit(workspaceGitLocation, "git sparse-checkout", sparseCheckoutArguments.toArray(String[]::new));
    }

    @Override
    public void excludeDependencyFolders(WorkspaceGitLocation workspaceGitLocation) {
        Path excludeFile = workspaceGitLocation.gitStorePath().resolve("info").resolve("exclude");
        try {
            Files.createDirectories(excludeFile.getParent());
            if (Files.isSymbolicLink(excludeFile)) {
                throw new IllegalStateException("The git exclude file is a link");
            }
            String currentExcludes = Files.exists(excludeFile, LinkOption.NOFOLLOW_LINKS)
                    ? Files.readString(excludeFile, StandardCharsets.UTF_8)
                    : "";
            if (currentExcludes.lines().anyMatch(line -> line.strip().equals(DEPENDENCY_FOLDER_EXCLUDE_PATTERN))) {
                return;
            }
            String separator = currentExcludes.isEmpty() || currentExcludes.endsWith("\n") ? "" : "\n";
            Files.writeString(excludeFile, currentExcludes + separator
                    + "# SecureDev: installed packages are private to the workspace and never committed\n"
                    + DEPENDENCY_FOLDER_EXCLUDE_PATTERN + "\n", StandardCharsets.UTF_8);
        } catch (IOException ioException) {
            throw new IllegalStateException("Could not write the git exclude file");
        }
    }

    @Override
    public void createBranch(WorkspaceGitLocation workspaceGitLocation, String newBranchName, String baseBranchName) {
        runLocalGit(workspaceGitLocation, "git switch -c", "switch", "--no-guess", "-c", newBranchName, baseBranchName);
    }

    @Override
    public String getCurrentBranchName(WorkspaceGitLocation workspaceGitLocation) {
        return runLocalGit(workspaceGitLocation, "git symbolic-ref", "symbolic-ref", "--quiet", "--short", "HEAD")
                .strip();
    }

    @Override
    public boolean hasLocalBranch(WorkspaceGitLocation workspaceGitLocation, String branchName) {
        String fullRefName = "refs/heads/" + branchName;
        // for-each-ref also matches "<ref>/..." prefixes, so compare whole lines.
        return runLocalGit(workspaceGitLocation, "git for-each-ref",
                "for-each-ref", "--format=%(refname)", "--", fullRefName)
                .lines().anyMatch(fullRefName::equals);
    }

    @Override
    public String getBranchHeadSha(WorkspaceGitLocation workspaceGitLocation, String branchName) {
        return runLocalGit(workspaceGitLocation, "git rev-parse",
                "rev-parse", "--verify", "--end-of-options", "refs/heads/" + branchName + "^{commit}").strip();
    }

    @Override
    public List<GitChangedFile> listChangedFiles(WorkspaceGitLocation workspaceGitLocation) {
        String porcelainOutput = runLocalGit(workspaceGitLocation, "git status",
                "status", "--porcelain=v1", "-z", "--untracked-files=all");
        return parsePorcelainStatus(porcelainOutput);
    }

    @Override
    public void discardChanges(WorkspaceGitLocation workspaceGitLocation, List<String> relativePaths) {
        if (relativePaths.isEmpty()) {
            return;
        }
        List<String> lsTreeArguments = new ArrayList<>(List.of("ls-tree", "-z", "--name-only", "HEAD", "--"));
        lsTreeArguments.addAll(relativePaths);
        List<String> pathsInHead = splitNulSeparated(runLocalGit(workspaceGitLocation, "git ls-tree HEAD",
                lsTreeArguments.toArray(String[]::new)));
        List<String> trackedPaths = relativePaths.stream().filter(pathsInHead::contains).toList();
        List<String> newPaths = relativePaths.stream().filter(path -> !pathsInHead.contains(path)).toList();
        if (!trackedPaths.isEmpty()) {
            List<String> checkoutArguments = new ArrayList<>(List.of("checkout", "-q", "HEAD", "--"));
            checkoutArguments.addAll(trackedPaths);
            runLocalGit(workspaceGitLocation, "git checkout HEAD", checkoutArguments.toArray(String[]::new));
        }
        if (!newPaths.isEmpty()) {
            List<String> unstageArguments = new ArrayList<>(List.of("rm", "--cached", "-q", "--ignore-unmatch", "--"));
            unstageArguments.addAll(newPaths);
            runLocalGit(workspaceGitLocation, "git rm --cached", unstageArguments.toArray(String[]::new));
            // git clean removes a symlink itself, never what it points to.
            List<String> cleanArguments = new ArrayList<>(List.of("clean", "-f", "-q", "--"));
            cleanArguments.addAll(newPaths);
            runLocalGit(workspaceGitLocation, "git clean", cleanArguments.toArray(String[]::new));
        }
    }

    @Override
    public GitDiffOutput diff(WorkspaceGitLocation workspaceGitLocation, List<String> relativePaths) {
        List<String> gitDiffArguments = new ArrayList<>(List.of(
                // No external diff programs or text converters: only git's own diff runs.
                "diff", "--no-color", "--no-ext-diff", "--no-textconv", "HEAD", "--"));
        gitDiffArguments.addAll(relativePaths);
        GitCommandRunner.GitCommandOutput gitDiffOutput = GitCommandRunner.runGitCommandForOutput(
                workspaceGitCommand(workspaceGitLocation, gitDiffArguments), null, Map.of(), workspaceGitLocation,
                GIT_LOCAL_COMMAND_TIMEOUT, "git diff");
        return new GitDiffOutput(gitDiffOutput.standardOutput(), gitDiffOutput.truncated());
    }

    @Override
    public String commit(WorkspaceGitLocation workspaceGitLocation, String commitMessage, List<String> relativePaths,
                         GitCommitAuthor commitAuthor) {
        // Unstage everything first, then stage ONLY the requested paths.
        runLocalGit(workspaceGitLocation, "git reset", "reset", "-q");
        List<String> gitAddArguments = new ArrayList<>(List.of("add", "-A", "--"));
        gitAddArguments.addAll(relativePaths);
        runLocalGit(workspaceGitLocation, "git add", gitAddArguments.toArray(String[]::new));

        GitCommandRunner.runGitCommandForOutput(workspaceGitCommand(workspaceGitLocation, List.of(
                        "-c", "core.hooksPath=/dev/null", "-c", "commit.gpgsign=false",
                        "commit", "--no-verify", "-q",
                        "--author=" + commitAuthor.authorName() + " <" + commitAuthor.authorEmail() + ">",
                        "-m", commitMessage)),
                null, SECUREDEV_COMMITTER_ENVIRONMENT, workspaceGitLocation, GIT_LOCAL_COMMAND_TIMEOUT, "git commit");
        return runLocalGit(workspaceGitLocation, "git rev-parse", "rev-parse", "--verify", "HEAD").strip();
    }

    @Override
    public void push(WorkspaceGitLocation workspaceGitLocation, String githubRepoFullName, String branchName,
                     String repositoryAccessToken) {
        String branchRefName = "refs/heads/" + branchName;
        try {
            // Explicit "<ref>:<same ref>" without "+": never forced, never another branch.
            GitCommandRunner.runGitCommandForOutput(workspaceGitCommand(workspaceGitLocation, List.of(
                            "-c", "core.hooksPath=/dev/null",
                            "push", "--porcelain", "--no-verify", "--no-recurse-submodules",
                            "--", toRemoteUrl(githubRepoFullName), branchRefName + ":" + branchRefName)),
                    repositoryAccessToken, Map.of(), workspaceGitLocation, GIT_NETWORK_TIMEOUT,
                    "git push of " + branchName);
        } catch (GitAuthenticationFailedException tokenRejected) {
            throw tokenRejected;
        } catch (IllegalStateException gitPushException) {
            String gitPushMessage = String.valueOf(gitPushException.getMessage());
            if (gitPushMessage.contains("[rejected]") || gitPushMessage.contains("[remote rejected]")) {
                throw new GitPushRejectedException("The remote rejected the push of " + branchName);
            }
            throw gitPushException;
        }
    }

    @Override
    public boolean remoteBranchExists(String githubRepoFullName, String branchName, String repositoryAccessToken) {
        String branchRefName = "refs/heads/" + branchName;
        String lsRemoteOutput = GitCommandRunner.runGitCommandForOutput(List.of(
                        "git", "ls-remote", "--heads", "--", toRemoteUrl(githubRepoFullName), branchRefName),
                repositoryAccessToken, Map.of(), GIT_NETWORK_TIMEOUT, "git ls-remote for " + githubRepoFullName)
                .standardOutput();
        // Output lines: "<sha>\t<ref>"; patterns match ref tails, so compare the exact ref.
        return lsRemoteOutput.lines().anyMatch(line -> line.endsWith("\t" + branchRefName));
    }

    private String toRemoteUrl(String githubRepoFullName) {
        return remoteUrlPrefix + githubRepoFullName + ".git";
    }

    /** Runs a local (no token) git command in the workspace and returns stdout. */
    private static String runLocalGit(WorkspaceGitLocation workspaceGitLocation, String safeGitTaskDescription,
                                      String... gitArguments) {
        return GitCommandRunner.runGitCommandForOutput(
                workspaceGitCommand(workspaceGitLocation, List.of(gitArguments)), null, Map.of(), workspaceGitLocation,
                GIT_LOCAL_COMMAND_TIMEOUT, safeGitTaskDescription).standardOutput();
    }

    /** "git -C &lt;work tree&gt; ...": user paths are relative to the work tree; GIT_DIR comes from the env. */
    private static List<String> workspaceGitCommand(WorkspaceGitLocation workspaceGitLocation, List<String> gitArguments) {
        List<String> gitCommand = new ArrayList<>(List.of("git", "-C", workspaceGitLocation.workTreePath().toString()));
        gitCommand.addAll(gitArguments);
        return gitCommand;
    }

    private static void createParentDirectory(Path path) {
        try {
            Files.createDirectories(path.getParent());
        } catch (IOException ioException) {
            throw new IllegalStateException("Could not create the git store folder");
        }
    }

    /** clone --separate-git-dir leaves a ".git" FILE ("gitdir: ...") in the work tree; it must go. */
    private static void deleteGitPointerFile(Path workTreePath) {
        Path gitPointerPath = workTreePath.resolve(GIT_DIRECTORY_NAME);
        if (!Files.isRegularFile(gitPointerPath, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("git clone left an unexpected .git entry in the workspace");
        }
        try {
            Files.delete(gitPointerPath);
        } catch (IOException ioException) {
            throw new IllegalStateException("Could not remove the .git pointer from the workspace");
        }
    }

    private static void requireNoGitEntryInWorkTree(Path workTreePath) {
        if (Files.exists(workTreePath.resolve(GIT_DIRECTORY_NAME), LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("The workspace still contains a .git entry after cloning");
        }
    }

    @Override
    public void fetchDefaultBranchFromMirror(WorkspaceGitLocation workspaceGitLocation, Path repositoryMirrorPath,
                                             String defaultBranchName) {
        requireBranchName(defaultBranchName);
        // A local path, so no token and no network; "+" because the default branch may have been force-pushed.
        runLocalGit(workspaceGitLocation, "git fetch from mirror", "fetch", "--no-tags", "--quiet", "--",
                repositoryMirrorPath.toString(),
                "+refs/heads/" + defaultBranchName + ":" + WorkspaceGitService.upstreamRefOf(defaultBranchName));
    }

    @Override
    public int countCommitsBehind(WorkspaceGitLocation workspaceGitLocation, String upstreamRef) {
        requireUpstreamRef(upstreamRef);
        return Integer.parseInt(runLocalGit(workspaceGitLocation, "git rev-list --count",
                "rev-list", "--count", "HEAD.." + upstreamRef).strip());
    }

    @Override
    public GitChangedPathNames listIncomingChangedPaths(WorkspaceGitLocation workspaceGitLocation, String upstreamRef) {
        requireUpstreamRef(upstreamRef);
        String nulSeparatedPaths = runLocalGit(workspaceGitLocation, "git diff incoming",
                "diff", "--no-renames", "--name-only", "-z", "HEAD..." + upstreamRef);
        List<String> incomingPaths = new ArrayList<>();
        for (String incomingPath : nulSeparatedPaths.split("\0")) {
            if (!incomingPath.isEmpty()) {
                if (incomingPaths.size() == MAX_INCOMING_CHANGED_PATHS) {
                    return new GitChangedPathNames(incomingPaths, true);
                }
                incomingPaths.add(incomingPath);
            }
        }
        return new GitChangedPathNames(incomingPaths, false);
    }

    @Override
    public GitMergeResult mergeDefaultBranchIntoCurrent(WorkspaceGitLocation workspaceGitLocation, String upstreamRef,
                                                        GitCommitAuthor commitAuthor) {
        requireUpstreamRef(upstreamRef);
        String headBeforeMerge = revParse(workspaceGitLocation, "HEAD");
        String upstreamCommitId = revParse(workspaceGitLocation, upstreamRef);
        if (isAncestor(workspaceGitLocation, upstreamCommitId, headBeforeMerge)) {
            return new GitMergeResult(GitMergeOutcome.UP_TO_DATE, headBeforeMerge, List.of());
        }
        boolean fastForward = isAncestor(workspaceGitLocation, headBeforeMerge, upstreamCommitId);
        if (!fastForward) {
            // In memory first: on conflicts the work tree is never touched (nothing outside the folder appears).
            List<String> conflictingPaths = findMergeConflictsInMemory(workspaceGitLocation, upstreamCommitId);
            if (!conflictingPaths.isEmpty()) {
                return new GitMergeResult(GitMergeOutcome.CONFLICT, headBeforeMerge, conflictingPaths);
            }
        }
        // Safety net: if the real merge still fails, it is aborted and the folder limits re-applied.
        try {
            runMerge(workspaceGitLocation, upstreamRef, commitAuthor);
        } catch (IllegalStateException mergeFailure) {
            return abortFailedMerge(workspaceGitLocation, headBeforeMerge);
        }
        reapplySparsePatternsIfEnabled(workspaceGitLocation);
        return new GitMergeResult(fastForward ? GitMergeOutcome.FAST_FORWARDED : GitMergeOutcome.MERGED,
                revParse(workspaceGitLocation, "HEAD"), List.of());
    }

    /**
     * `git merge-tree --write-tree`: the whole merge in the object store only (no index, no work tree, no refs).
     * Exit 0 = clean, 1 = conflicts (their paths follow the tree id); anything else is a failure.
     */
    private static List<String> findMergeConflictsInMemory(WorkspaceGitLocation workspaceGitLocation,
                                                           String upstreamCommitId) {
        GitCommandRunner.GitCommandOutput mergeTreeOutput = GitCommandRunner.runGitCommandForOutput(
                workspaceGitCommand(workspaceGitLocation, List.of(
                        "merge-tree", "--write-tree", "--name-only", "--no-messages", "-z", "HEAD", upstreamCommitId)),
                null, Map.of(), workspaceGitLocation, GIT_LOCAL_COMMAND_TIMEOUT, "git merge-tree", Set.of(0, 1));
        if (mergeTreeOutput.exitCode() == 0) {
            return List.of();
        }
        List<String> treeIdAndPaths = splitNulSeparated(mergeTreeOutput.standardOutput());
        List<String> conflictingPaths = treeIdAndPaths.size() > 1
                ? List.copyOf(new LinkedHashSet<>(treeIdAndPaths.subList(1, treeIdAndPaths.size())))
                : List.of();
        if (conflictingPaths.isEmpty()) {
            throw new IllegalStateException("git merge-tree reported conflicts without paths");
        }
        return conflictingPaths;
    }

    /** Hooks off, no editor, no signing; the member is the author and SecureDev the committer. */
    private static void runMerge(WorkspaceGitLocation workspaceGitLocation, String upstreamRef,
                                 GitCommitAuthor commitAuthor) {
        Map<String, String> mergeEnvironment = new HashMap<>(SECUREDEV_COMMITTER_ENVIRONMENT);
        mergeEnvironment.put("GIT_AUTHOR_NAME", commitAuthor.authorName());
        mergeEnvironment.put("GIT_AUTHOR_EMAIL", commitAuthor.authorEmail());
        mergeEnvironment.put("GIT_MERGE_AUTOEDIT", "no");
        GitCommandRunner.runGitCommandForOutput(workspaceGitCommand(workspaceGitLocation, List.of(
                        "-c", "core.hooksPath=/dev/null", "-c", "commit.gpgsign=false",
                        "merge", "--no-edit", "--no-verify", "--no-stat", "-q", upstreamRef)),
                null, mergeEnvironment, workspaceGitLocation, GIT_LOCAL_COMMAND_TIMEOUT, "git merge");
    }

    /**
     * Collects conflicting paths, aborts, and verifies HEAD + tree are back at the pre-merge commit (the caller
     * guaranteed a clean tree, so a hard reset to that commit is the last-resort restore).
     */
    private static GitMergeResult abortFailedMerge(WorkspaceGitLocation workspaceGitLocation, String headBeforeMerge) {
        List<String> conflictingPaths = splitNulSeparated(runLocalGit(workspaceGitLocation, "git diff unmerged",
                "diff", "--name-only", "--diff-filter=U", "-z"));
        if (hasMergeInProgress(workspaceGitLocation)) {
            runLocalGit(workspaceGitLocation, "git merge --abort", "merge", "--abort");
        }
        if (!isBackAt(workspaceGitLocation, headBeforeMerge)) {
            runLocalGit(workspaceGitLocation, "git reset to pre-merge commit", "reset", "--hard", "-q", headBeforeMerge);
            if (!isBackAt(workspaceGitLocation, headBeforeMerge)) {
                throw new IllegalStateException("Workspace could not be restored after a failed merge");
            }
        }
        reapplySparsePatternsIfEnabled(workspaceGitLocation);
        if (conflictingPaths.isEmpty()) {
            throw new IllegalStateException("git merge failed");
        }
        return new GitMergeResult(GitMergeOutcome.CONFLICT, headBeforeMerge, conflictingPaths);
    }

    /**
     * A merge writes files it had to merge or that conflicted even outside the sparse patterns, and clears their
     * skip-worktree bit; an abort does not undo that. Re-applying the patterns removes them from disk again.
     */
    private static void reapplySparsePatternsIfEnabled(WorkspaceGitLocation workspaceGitLocation) {
        String sparseCheckoutSetting;
        try {
            sparseCheckoutSetting = runLocalGit(workspaceGitLocation, "git config core.sparseCheckout",
                    "config", "--get", "core.sparseCheckout").strip();
        } catch (IllegalStateException notSet) {
            return;
        }
        if ("true".equalsIgnoreCase(sparseCheckoutSetting)) {
            runLocalGit(workspaceGitLocation, "git sparse-checkout reapply", "sparse-checkout", "reapply");
        }
    }

    private static boolean isBackAt(WorkspaceGitLocation workspaceGitLocation, String expectedHead) {
        return expectedHead.equals(revParse(workspaceGitLocation, "HEAD"))
                && !hasMergeInProgress(workspaceGitLocation)
                && runLocalGit(workspaceGitLocation, "git status", "status", "--porcelain=v1", "-z").isEmpty();
    }

    private static boolean hasMergeInProgress(WorkspaceGitLocation workspaceGitLocation) {
        try {
            runLocalGit(workspaceGitLocation, "git rev-parse MERGE_HEAD", "rev-parse", "-q", "--verify", "MERGE_HEAD");
            return true;
        } catch (IllegalStateException noMergeHead) {
            return false;
        }
    }

    private static boolean isAncestor(WorkspaceGitLocation workspaceGitLocation, String ancestorCommitId,
                                      String descendantCommitId) {
        try {
            runLocalGit(workspaceGitLocation, "git merge-base --is-ancestor",
                    "merge-base", "--is-ancestor", ancestorCommitId, descendantCommitId);
            return true;
        } catch (IllegalStateException notAncestor) {
            return false;
        }
    }

    private static String revParse(WorkspaceGitLocation workspaceGitLocation, String revision) {
        return runLocalGit(workspaceGitLocation, "git rev-parse", "rev-parse", "--verify", revision + "^{commit}").strip();
    }

    private static List<String> splitNulSeparated(String nulSeparatedText) {
        List<String> parts = new ArrayList<>();
        for (String part : nulSeparatedText.split("\0")) {
            if (!part.isEmpty()) {
                parts.add(part);
            }
        }
        return parts;
    }

    private static void requireBranchName(String branchName) {
        if (branchName == null || !DEFAULT_BRANCH_NAME_PATTERN.matcher(branchName).matches()
                || branchName.contains("..") || branchName.startsWith("-")) {
            throw new IllegalArgumentException("Invalid branch name");
        }
    }

    private static void requireUpstreamRef(String upstreamRef) {
        if (upstreamRef == null || !UPSTREAM_REF_PATTERN.matcher(upstreamRef).matches() || upstreamRef.contains("..")) {
            throw new IllegalArgumentException("Invalid upstream ref");
        }
    }

    /** "src/a b" → "/src/a b/" with gitignore-style special characters escaped (matches that folder only). */
    static String toSparseCheckoutPattern(String sparseFolderPath) {
        return escapeSparsePath(sparseFolderPath) + "/";
    }

    /** "package.json" → "/package.json": that root file only (no trailing "/", so never a folder of that name). */
    static String toSparseRootFilePattern(String rootFileName) {
        return escapeSparsePath(rootFileName);
    }

    private static String escapeSparsePath(String path) {
        StringBuilder sparseCheckoutPattern = new StringBuilder("/");
        for (char pathCharacter : path.toCharArray()) {
            if ("\\*?[]!#".indexOf(pathCharacter) >= 0) {
                sparseCheckoutPattern.append('\\');
            }
            sparseCheckoutPattern.append(pathCharacter);
        }
        if (path.endsWith(" ")) {
            // A trailing space would be ignored by git; escape it.
            sparseCheckoutPattern.insert(sparseCheckoutPattern.length() - 1, '\\');
        }
        return sparseCheckoutPattern.toString();
    }

    /** Parses `git status --porcelain=v1 -z`: "XY path\0", renames/copies add "old path\0". */
    static List<GitChangedFile> parsePorcelainStatus(String porcelainOutput) {
        List<GitChangedFile> changedFiles = new ArrayList<>();
        String[] statusEntries = porcelainOutput.split("\0");
        for (int entryIndex = 0; entryIndex < statusEntries.length; entryIndex++) {
            String statusEntry = statusEntries[entryIndex];
            if (statusEntry.length() < 4) {
                continue;
            }
            String statusCode = statusEntry.substring(0, 2);
            String changedPath = statusEntry.substring(3);
            String previousPath = null;
            if (statusCode.indexOf('R') >= 0 || statusCode.indexOf('C') >= 0) {
                previousPath = (entryIndex + 1 < statusEntries.length) ? statusEntries[++entryIndex] : null;
            }
            changedFiles.add(new GitChangedFile(changedPath, previousPath, toGitChangeType(statusCode)));
        }
        return changedFiles;
    }

    private static GitChangeType toGitChangeType(String statusCode) {
        if (statusCode.equals("??")) {
            return GitChangeType.UNTRACKED;
        }
        if (statusCode.indexOf('R') >= 0) {
            return GitChangeType.RENAMED;
        }
        if (statusCode.indexOf('D') >= 0) {
            return GitChangeType.DELETED;
        }
        if (statusCode.indexOf('A') >= 0 || statusCode.indexOf('C') >= 0) {
            return GitChangeType.ADDED;
        }
        if (statusCode.indexOf('M') >= 0 || statusCode.indexOf('T') >= 0) {
            return GitChangeType.MODIFIED;
        }
        return GitChangeType.OTHER;
    }
}
