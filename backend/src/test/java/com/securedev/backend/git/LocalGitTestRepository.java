package com.securedev.backend.git;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Test helper: a local bare repo (stands in for GitHub) plus a work tree that pushes commits to it. */
public final class LocalGitTestRepository {

    private final Path bareRepositoryPath;
    private final Path workTreePath;
    private int commitCount;

    /** Creates {@code <remoteRoot>/<githubRepoFullName>.git} with one commit on main. */
    public LocalGitTestRepository(Path remoteRoot, String githubRepoFullName, Path workTreePath) throws IOException {
        this.bareRepositoryPath = remoteRoot.resolve(githubRepoFullName + ".git");
        this.workTreePath = workTreePath;
        Files.createDirectories(bareRepositoryPath.getParent());
        runGit(null, "init", "--bare", "--initial-branch=main", bareRepositoryPath.toString());
        runGit(null, "init", "--initial-branch=main", workTreePath.toString());
        pushNewCommit();
    }

    /** Adds a commit (changing README.md) and pushes it to the bare repo; returns its sha. */
    public String pushNewCommit() throws IOException {
        commitCount++;
        return pushFile("README.md", "commit " + commitCount + "\n");
    }

    /** Writes one file, commits it and pushes main to the bare repo; returns the new sha. */
    public String pushFile(String relativePath, String fileContent) throws IOException {
        Path filePath = workTreePath.resolve(relativePath);
        Files.createDirectories(filePath.getParent());
        Files.writeString(filePath, fileContent);
        runGit(workTreePath, "add", "--", relativePath);
        runGit(workTreePath, "-c", "user.name=SecureDev Test", "-c", "user.email=test@securedev.local",
                "-c", "commit.gpgsign=false", "commit", "-q", "-m", "update " + relativePath);
        runGit(workTreePath, "push", "-q", bareRepositoryPath.toString(), "main");
        return runGit(workTreePath, "rev-parse", "HEAD");
    }

    public Path bareRepositoryPath() {
        return bareRepositoryPath;
    }

    /** A real WorkspaceGitService whose "GitHub" is a local folder URL (e.g. file:///tmp/remote/). */
    public static WorkspaceGitService workspaceGitServiceForRemote(String remoteUrlPrefix) {
        return new WorkspaceGitServiceImpl(remoteUrlPrefix);
    }

    /** Runs git (optionally in a folder) and returns its trimmed output; fails the test on error. */
    public static String runGit(Path workingDirectory, String... gitArguments) throws IOException {
        return runGit(workingDirectory, null, gitArguments);
    }

    /** Runs git inside a workspace (its work tree has no .git: GIT_DIR/GIT_WORK_TREE point at the store). */
    public static String runGitInWorkspace(WorkspaceGitLocation workspaceGitLocation, String... gitArguments)
            throws IOException {
        return runGit(workspaceGitLocation.workTreePath(), workspaceGitLocation, gitArguments);
    }

    private static String runGit(Path workingDirectory, WorkspaceGitLocation workspaceGitLocation,
                                 String... gitArguments) throws IOException {
        List<String> gitCommand = new ArrayList<>();
        gitCommand.add("git");
        if (workingDirectory != null) {
            gitCommand.add("-C");
            gitCommand.add(workingDirectory.toString());
        }
        gitCommand.addAll(List.of(gitArguments));
        ProcessBuilder gitProcessBuilder = new ProcessBuilder(gitCommand).redirectErrorStream(true);
        if (workspaceGitLocation != null) {
            gitProcessBuilder.environment().put("GIT_DIR", workspaceGitLocation.gitStorePath().toString());
            gitProcessBuilder.environment().put("GIT_WORK_TREE", workspaceGitLocation.workTreePath().toString());
        }
        Process gitProcess = gitProcessBuilder.start();
        String gitOutput = new String(gitProcess.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        try {
            if (gitProcess.waitFor() != 0) {
                throw new IllegalStateException("git " + String.join(" ", gitArguments) + " failed: " + gitOutput);
            }
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interruptedException);
        }
        return gitOutput;
    }
}
