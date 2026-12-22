package com.securedev.backend.git;

import java.nio.file.Path;
import java.util.List;

/**
 * All git commands SecureDev runs on the server. Tokens are never stored on disk.
 * Every workspace command runs on a {@link WorkspaceGitLocation}: the git data lives in a separate store,
 * the work tree holds no .git entry.
 * Callers must check access, folder scope and branch ownership BEFORE calling;
 * branch names must already be validated with {@link BranchNamePolicy}.
 *
 * @throws IllegalStateException (all methods) if git fails; the message contains no token
 */
public interface WorkspaceGitService {

    /**
     * Fast local clone of one branch from the project's mirror into a NEW workspace: git data into the
     * location's store, files into its work tree (no .git left there). No token is used; origin is then
     * set to the plain GitHub URL.
     *
     * @param sparseFolderPath the member's shared folder (e.g. "src"): only that folder is written to disk;
     *                         null = the whole repository
     */
    default void cloneWorkspaceFromMirror(Path repositoryMirrorPath, String branchName, String githubRepoFullName,
                                          WorkspaceGitLocation workspaceGitLocation, String sparseFolderPath) {
        cloneWorkspaceFromMirror(repositoryMirrorPath, branchName, githubRepoFullName, workspaceGitLocation,
                sparseFolderPath, List.of());
    }

    /**
     * Same, plus root-level files written next to the shared folder (folder members' read-only build files,
     * e.g. "package.json"). Ignored when sparseFolderPath is null (the whole repository is there anyway).
     */
    void cloneWorkspaceFromMirror(Path repositoryMirrorPath, String branchName, String githubRepoFullName,
                                  WorkspaceGitLocation workspaceGitLocation, String sparseFolderPath,
                                  List<String> sparseRootFileNames);

    /**
     * Re-applies the folder + root files to an existing sparse workspace: new build files appear, removed ones
     * disappear (git keeps a removed file that has local changes). The caller holds the workspace's git lock.
     */
    void applySparseCheckout(WorkspaceGitLocation workspaceGitLocation, String sparseFolderPath,
                             List<String> sparseRootFileNames);

    /**
     * Feature I2: "node_modules/" (any depth) in the store's info/exclude, so installed packages never show as
     * changes and can never be committed. Idempotent; the store is server-side only (never mounted).
     */
    void excludeDependencyFolders(WorkspaceGitLocation workspaceGitLocation);

    /** Creates a new local branch from baseBranchName and checks it out (uncommitted changes are kept). */
    void createBranch(WorkspaceGitLocation workspaceGitLocation, String newBranchName, String baseBranchName);

    /** Name of the checked-out branch, e.g. "main". */
    String getCurrentBranchName(WorkspaceGitLocation workspaceGitLocation);

    /** True if refs/heads/&lt;branchName&gt; exists in this workspace. */
    boolean hasLocalBranch(WorkspaceGitLocation workspaceGitLocation, String branchName);

    /** Commit sha the local branch points to. */
    String getBranchHeadSha(WorkspaceGitLocation workspaceGitLocation, String branchName);

    /** Uncommitted changes (`git status --porcelain`), including untracked files. */
    List<GitChangedFile> listChangedFiles(WorkspaceGitLocation workspaceGitLocation);

    /**
     * Throws away uncommitted changes of exactly these paths: files in HEAD are restored (index and work tree),
     * files not in HEAD are unstaged and removed. The caller holds the workspace's git lock and has checked
     * every path is in the caller's scope and has changes.
     */
    void discardChanges(WorkspaceGitLocation workspaceGitLocation, List<String> relativePaths);

    /** `git diff HEAD` limited to these paths (empty list = whole workspace); size-capped. */
    GitDiffOutput diff(WorkspaceGitLocation workspaceGitLocation, List<String> relativePaths);

    /**
     * Commits ONLY these paths on the current branch: author = the member, committer = SecureDev.
     * Hooks and commit signing are disabled.
     *
     * @return the new commit sha
     */
    String commit(WorkspaceGitLocation workspaceGitLocation, String commitMessage, List<String> relativePaths,
                  GitCommitAuthor commitAuthor);

    /**
     * Pushes refs/heads/&lt;branch&gt; to the same branch on GitHub. Never forced; the URL is only an
     * argument (nothing is saved in the git config); the token goes only through env vars.
     *
     * @throws GitPushRejectedException if GitHub refuses the update (e.g. non-fast-forward)
     */
    void push(WorkspaceGitLocation workspaceGitLocation, String githubRepoFullName, String branchName,
              String repositoryAccessToken);

    /** True if the branch exists on GitHub (`git ls-remote`). */
    boolean remoteBranchExists(String githubRepoFullName, String branchName, String repositoryAccessToken);

    /** Upstream ref a fetched default branch lands in, e.g. "refs/remotes/origin/main". */
    static String upstreamRefOf(String defaultBranchName) {
        return "refs/remotes/origin/" + defaultBranchName;
    }

    /**
     * Copies the default branch from the project's mirror into {@link #upstreamRefOf}: local disk only, no token,
     * no network. Never touches the work tree or the current branch.
     */
    void fetchDefaultBranchFromMirror(WorkspaceGitLocation workspaceGitLocation, Path repositoryMirrorPath,
                                      String defaultBranchName);

    /** Commits on upstreamRef that the current HEAD does not have. */
    int countCommitsBehind(WorkspaceGitLocation workspaceGitLocation, String upstreamRef);

    /**
     * Paths the upstream changed since it and HEAD split (what an update would bring in). Names only, at most
     * 5,000. SERVER USE ONLY (counting per member folder).
     */
    GitChangedPathNames listIncomingChangedPaths(WorkspaceGitLocation workspaceGitLocation, String upstreamRef);

    /**
     * Merges upstreamRef into the current branch: fast-forward when possible, else a merge commit (member =
     * author, SecureDev = committer, no hooks, no editor). Conflicts are found IN MEMORY first
     * (`git merge-tree --write-tree`): then the work tree, index and HEAD are never touched. Safety net: if the
     * real merge still fails it is aborted, HEAD/index/tree are verified back at the pre-merge commit, and the
     * sparse patterns are re-applied (as after every merge).
     * The caller holds the workspace's git lock and has checked there are no uncommitted changes.
     *
     * @throws IllegalStateException if git fails for another reason (message has no path or token)
     */
    GitMergeResult mergeDefaultBranchIntoCurrent(WorkspaceGitLocation workspaceGitLocation, String upstreamRef,
                                                 GitCommitAuthor commitAuthor);
}
