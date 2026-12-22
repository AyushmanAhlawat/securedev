package com.securedev.backend.git;

import java.nio.file.Path;
import java.util.Optional;

/**
 * One bare mirror per shared project on the server, so each repo is downloaded from GitHub only once.
 * Workspaces are then cloned locally from the mirror.
 */
public interface RepositoryMirrorService {

    /**
     * Returns the project's mirror folder: cloned on first use, fetched again only when older than the
     * refresh interval. Safe to call from many threads (one lock per project).
     * The token is used for this call only and never written to disk.
     *
     * @throws IllegalStateException if git fails (message contains no token)
     */
    Path ensureFreshRepositoryMirror(Long sharedProjectId, String githubRepoFullName, String repositoryAccessToken);

    /**
     * Fetches the project's mirror NOW, ignoring the refresh interval (e.g. GitHub said a push happened).
     * Same per-project lock as {@link #ensureFreshRepositoryMirror}. Does nothing if there is no mirror yet:
     * the first workspace will clone it.
     *
     * @return true if the mirror was fetched, false if there is no mirror
     * @throws IllegalStateException if git fails (message contains no token)
     */
    boolean refreshRepositoryMirror(Long sharedProjectId, String githubRepoFullName, String repositoryAccessToken);

    /** True once the project's mirror has been cloned. */
    boolean hasRepositoryMirror(Long sharedProjectId);

    /** The mirror folder if it exists (no clone, no fetch). INTERNAL path: never log or send it. */
    Optional<Path> findRepositoryMirrorPath(Long sharedProjectId);

    /** True if the mirror has this commit (40 hex). False for no mirror, an unknown commit or an invalid id. */
    boolean containsCommit(Long sharedProjectId, String commitId);

    /**
     * Paths changed from fromCommitId to toCommitId (both 40 hex; fromCommitId all zeros = every file of
     * toCommitId). Names only, at most 5,000. SERVER USE ONLY.
     *
     * @throws IllegalArgumentException invalid commit ids
     * @throws IllegalStateException    no mirror, unknown commit, or git fails (no path or token in the message)
     */
    GitChangedPathNames listChangedPathsBetween(Long sharedProjectId, String fromCommitId, String toCommitId);

    /**
     * Commits reachable from toCommitId but not fromCommitId (fromCommitId all zeros = all of toCommitId's history).
     *
     * @throws IllegalArgumentException invalid commit ids
     * @throws IllegalStateException    no mirror, unknown commit, or git fails
     */
    int countCommitsBetween(Long sharedProjectId, String fromCommitId, String toCommitId);

    /**
     * Reads one small ROOT-level file of a branch straight from the mirror (no checkout, no network).
     * Links, folders and submodules are not files and give empty.
     *
     * @return empty if there is no mirror yet, or the branch has no such regular file
     * @throws IllegalArgumentException invalid branch or file name
     * @throws IllegalStateException    the file is larger than maxBytes, or git fails (no path or token in the message)
     */
    Optional<String> readRootFileAtBranch(Long sharedProjectId, String branchName, String fileName, int maxBytes);

    /**
     * Same, for a file in a folder, e.g. ".securedev/services.yaml" (at most 10 segments, no "..", no ".git").
     * Only a regular file counts: a link, or a path through a linked folder, gives empty.
     *
     * @throws IllegalArgumentException invalid branch or path
     * @throws IllegalStateException    larger than maxBytes, or git fails
     */
    Optional<String> readFileAtBranch(Long sharedProjectId, String branchName, String relativePath, int maxBytes);

    /**
     * True if the branch has a regular ROOT-level file with this name in the mirror (not a folder, link or
     * submodule). False if there is no mirror.
     *
     * @throws IllegalArgumentException invalid branch or file name
     */
    boolean hasRegularRootFileAtBranch(Long sharedProjectId, String branchName, String fileName);
}
