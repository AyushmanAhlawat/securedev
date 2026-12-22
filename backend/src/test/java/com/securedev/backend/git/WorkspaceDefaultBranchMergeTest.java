package com.securedev.backend.git;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature K (K2) with real git: a local bare repo stands in for the project's mirror. Fetch is local only;
 * merges fast-forward, merge (member = author, SecureDev = committer) or report UP_TO_DATE; a conflict is always
 * aborted with HEAD, index and tree exactly as before; sparse workspaces keep their patterns.
 */
class WorkspaceDefaultBranchMergeTest {

    private static final String UPSTREAM_REF = WorkspaceGitService.upstreamRefOf("main");
    private static final GitCommitAuthor MEMBER = new GitCommitAuthor("member", "7+member@users.noreply.github.com");

    @TempDir
    Path temporaryDirectory;

    private LocalGitTestRepository mirrorStandIn;
    private WorkspaceGitService workspaceGitService;
    private WorkspaceGitLocation workspaceGitLocation;

    @BeforeEach
    void cloneAWorkspace() throws IOException {
        Path remoteRoot = temporaryDirectory.resolve("remote");
        mirrorStandIn = new LocalGitTestRepository(remoteRoot, "acme/demo-repo", temporaryDirectory.resolve("author-work-tree"));
        mirrorStandIn.pushFile("src/App.java", "class App {\n    int value = 1;\n}\n");
        mirrorStandIn.pushFile("package.json", "{}\n");
        mirrorStandIn.pushFile("docs/guide.md", "guide\n");
        workspaceGitService = LocalGitTestRepository.workspaceGitServiceForRemote(remoteRoot.toUri().toString());
        workspaceGitLocation = new WorkspaceGitLocation(temporaryDirectory.resolve("stores/ws-merge.git"),
                temporaryDirectory.resolve("workspaces/ws-merge"));
    }

    private void cloneWholeRepository() {
        workspaceGitService.cloneWorkspaceFromMirror(mirrorStandIn.bareRepositoryPath(), "main", "acme/demo-repo",
                workspaceGitLocation, null);
    }

    private int fetchAndCountBehind() {
        workspaceGitService.fetchDefaultBranchFromMirror(workspaceGitLocation, mirrorStandIn.bareRepositoryPath(), "main");
        return workspaceGitService.countCommitsBehind(workspaceGitLocation, UPSTREAM_REF);
    }

    private String git(String... gitArguments) throws IOException {
        return LocalGitTestRepository.runGitInWorkspace(workspaceGitLocation, gitArguments);
    }

    private void commitInWorkspace(String relativePath, String fileContent) throws IOException {
        Files.writeString(workspaceGitLocation.workTreePath().resolve(relativePath), fileContent);
        workspaceGitService.commit(workspaceGitLocation, "member change", List.of(relativePath), MEMBER);
    }

    @Test
    void fetchCountsBehindAndListsIncomingPathsWithoutTouchingTheWorkTree() throws IOException {
        cloneWholeRepository();
        assertEquals(0, fetchAndCountBehind());

        mirrorStandIn.pushFile("src/New.java", "class New {}\n");
        mirrorStandIn.pushFile("docs/guide.md", "guide v2\n");

        assertEquals(2, fetchAndCountBehind());
        GitChangedPathNames incomingPaths = workspaceGitService.listIncomingChangedPaths(workspaceGitLocation, UPSTREAM_REF);
        assertEquals(List.of("docs/guide.md", "src/New.java"), incomingPaths.paths().stream().sorted().toList());
        assertFalse(incomingPaths.truncated());
        assertFalse(Files.exists(workspaceGitLocation.workTreePath().resolve("src/New.java")), "fetch never checks out");
        assertFalse(Files.exists(workspaceGitLocation.workTreePath().resolve(".git")));
    }

    @Test
    void noOwnCommitsFastForwardsAndThenItIsUpToDate() throws IOException {
        cloneWholeRepository();
        String newMainCommit = mirrorStandIn.pushFile("src/New.java", "class New {}\n");
        fetchAndCountBehind();

        GitMergeResult mergeResult = workspaceGitService.mergeDefaultBranchIntoCurrent(workspaceGitLocation, UPSTREAM_REF, MEMBER);

        assertEquals(GitMergeOutcome.FAST_FORWARDED, mergeResult.outcome());
        assertEquals(newMainCommit, mergeResult.headCommitId());
        assertTrue(Files.exists(workspaceGitLocation.workTreePath().resolve("src/New.java")));
        assertEquals(0, fetchAndCountBehind());
        assertEquals(GitMergeOutcome.UP_TO_DATE,
                workspaceGitService.mergeDefaultBranchIntoCurrent(workspaceGitLocation, UPSTREAM_REF, MEMBER).outcome());
    }

    @Test
    void ownCommitsGetAMergeCommitWithMemberAsAuthorAndSecureDevAsCommitter() throws IOException {
        cloneWholeRepository();
        workspaceGitService.createBranch(workspaceGitLocation, "securedev/member/fix", "main");
        commitInWorkspace("src/Mine.java", "class Mine {}\n");
        mirrorStandIn.pushFile("src/Theirs.java", "class Theirs {}\n");
        assertEquals(1, fetchAndCountBehind());

        GitMergeResult mergeResult = workspaceGitService.mergeDefaultBranchIntoCurrent(workspaceGitLocation, UPSTREAM_REF, MEMBER);

        assertEquals(GitMergeOutcome.MERGED, mergeResult.outcome());
        assertEquals(mergeResult.headCommitId(), git("rev-parse", "HEAD"));
        assertEquals(2, git("rev-list", "--parents", "-n", "1", "HEAD").split(" ").length - 1, "a real merge commit");
        assertEquals("member <7+member@users.noreply.github.com>", git("log", "-1", "--format=%an <%ae>"));
        assertEquals("SecureDev", git("log", "-1", "--format=%cn"));
        assertEquals("securedev/member/fix", workspaceGitService.getCurrentBranchName(workspaceGitLocation));
        assertTrue(Files.exists(workspaceGitLocation.workTreePath().resolve("src/Theirs.java")));
        assertTrue(Files.exists(workspaceGitLocation.workTreePath().resolve("src/Mine.java")));
        assertEquals(0, fetchAndCountBehind());
    }

    @Test
    void conflictIsAbortedAndTheWorkspaceIsExactlyAsBefore() throws IOException {
        cloneWholeRepository();
        workspaceGitService.createBranch(workspaceGitLocation, "securedev/member/fix", "main");
        String memberVersion = "class App {\n    int value = 2;\n}\n";
        commitInWorkspace("src/App.java", memberVersion);
        mirrorStandIn.pushFile("src/App.java", "class App {\n    int value = 3;\n}\n");
        mirrorStandIn.pushFile("docs/guide.md", "guide v2\n");
        fetchAndCountBehind();
        String headBefore = git("rev-parse", "HEAD");

        GitMergeResult mergeResult = workspaceGitService.mergeDefaultBranchIntoCurrent(workspaceGitLocation, UPSTREAM_REF, MEMBER);

        assertEquals(GitMergeOutcome.CONFLICT, mergeResult.outcome());
        assertEquals(List.of("src/App.java"), mergeResult.conflictingPaths());
        assertEquals(headBefore, mergeResult.headCommitId());
        assertEquals(headBefore, git("rev-parse", "HEAD"));
        assertEquals("", git("status", "--porcelain"), "index and work tree clean");
        assertEquals(memberVersion, Files.readString(workspaceGitLocation.workTreePath().resolve("src/App.java")));
        assertEquals("guide\n", Files.readString(workspaceGitLocation.workTreePath().resolve("docs/guide.md")),
                "non-conflicting incoming changes were rolled back too");
        assertThrows(IllegalStateException.class, () -> git("rev-parse", "-q", "--verify", "MERGE_HEAD"), "no merge in progress");
    }

    @Test
    void sparseWorkspaceKeepsItsFolderAndBuildFilesAfterAMerge() throws IOException {
        workspaceGitService.cloneWorkspaceFromMirror(mirrorStandIn.bareRepositoryPath(), "main", "acme/demo-repo",
                workspaceGitLocation, "src", List.of("package.json"));
        String sparsePatternsBefore = git("sparse-checkout", "list");
        workspaceGitService.createBranch(workspaceGitLocation, "securedev/member/fix", "main");
        commitInWorkspace("src/Mine.java", "class Mine {}\n");
        mirrorStandIn.pushFile("docs/secret-plan.md", "not shared\n");
        mirrorStandIn.pushFile("src/Theirs.java", "class Theirs {}\n");
        fetchAndCountBehind();

        assertEquals(GitMergeOutcome.MERGED,
                workspaceGitService.mergeDefaultBranchIntoCurrent(workspaceGitLocation, UPSTREAM_REF, MEMBER).outcome());

        assertEquals(sparsePatternsBefore, git("sparse-checkout", "list"));
        try (Stream<Path> workTreeEntries = Files.list(workspaceGitLocation.workTreePath())) {
            assertEquals(List.of("package.json", "src"),
                    workTreeEntries.map(path -> path.getFileName().toString()).sorted().toList());
        }
        assertTrue(Files.exists(workspaceGitLocation.workTreePath().resolve("src/Theirs.java")));
        assertEquals("not shared", git("show", "HEAD:docs/secret-plan.md"), "in the commit, never on disk");
        assertEquals("", git("status", "--porcelain"));
    }

    @Test
    void aConflictIsFoundInMemoryAndAnOutOfFolderFileNeverAppearsOnDisk() throws IOException {
        workspaceGitService.cloneWorkspaceFromMirror(mirrorStandIn.bareRepositoryPath(), "main", "acme/demo-repo",
                workspaceGitLocation, "src", List.of("package.json"));
        workspaceGitService.createBranch(workspaceGitLocation, "securedev/member/fix", "main");
        commitInWorkspace("src/App.java", "class App {\n    int value = 2;\n}\n");
        // An older commit of the branch changed a file outside today's folder (e.g. before the scope shrank).
        git("sparse-checkout", "disable");
        commitInWorkspace("docs/guide.md", "member guide\n");
        workspaceGitService.applySparseCheckout(workspaceGitLocation, "src", List.of("package.json"));
        mirrorStandIn.pushFile("src/App.java", "class App {\n    int value = 3;\n}\n");
        mirrorStandIn.pushFile("docs/guide.md", "main guide\n");
        fetchAndCountBehind();
        String headBefore = git("rev-parse", "HEAD");
        Path outOfFolderPath = workspaceGitLocation.workTreePath().resolve("docs");
        assertFalse(Files.exists(outOfFolderPath));

        List<String> gitSubcommands = new CopyOnWriteArrayList<>();
        List<Boolean> outOfFolderSeen = new CopyOnWriteArrayList<>();
        GitCommandRunner.gitProcessObserverForTests = gitProcessBuilder -> {
            gitSubcommands.add(subcommandOf(gitProcessBuilder.command()));
            outOfFolderSeen.add(Files.exists(outOfFolderPath));
        };
        GitMergeResult mergeResult;
        try {
            mergeResult = workspaceGitService.mergeDefaultBranchIntoCurrent(workspaceGitLocation, UPSTREAM_REF, MEMBER);
        } finally {
            GitCommandRunner.gitProcessObserverForTests = null;
        }

        assertEquals(GitMergeOutcome.CONFLICT, mergeResult.outcome());
        assertEquals(List.of("docs/guide.md", "src/App.java"), mergeResult.conflictingPaths().stream().sorted().toList(),
                "ALL paths here; the service filters them to the folder");
        assertTrue(gitSubcommands.contains("merge-tree"));
        for (String workTreeChangingSubcommand : List.of("merge", "checkout", "reset", "sparse-checkout", "read-tree")) {
            assertFalse(gitSubcommands.contains(workTreeChangingSubcommand),
                    "the work tree is never touched on a conflict: " + gitSubcommands);
        }
        assertFalse(outOfFolderSeen.contains(true), "never on disk at any point");
        assertFalse(Files.exists(outOfFolderPath));
        assertEquals(headBefore, git("rev-parse", "HEAD"));
        assertEquals("", git("status", "--porcelain"));
    }

    /** "git -C dir [-c k=v]... sub ..." → "sub". */
    private static String subcommandOf(List<String> gitCommand) {
        int argumentIndex = 1;
        while (argumentIndex < gitCommand.size()) {
            String argument = gitCommand.get(argumentIndex);
            if (argument.equals("-C") || argument.equals("-c")) {
                argumentIndex += 2;
            } else {
                return argument;
            }
        }
        return "";
    }

    @Test
    void refsAndBranchNamesAreValidated() {
        cloneWholeRepository();
        assertThrows(IllegalArgumentException.class, () -> workspaceGitService.fetchDefaultBranchFromMirror(
                workspaceGitLocation, mirrorStandIn.bareRepositoryPath(), "--upload-pack=evil"));
        assertThrows(IllegalArgumentException.class, () -> workspaceGitService.fetchDefaultBranchFromMirror(
                workspaceGitLocation, mirrorStandIn.bareRepositoryPath(), "../main"));
        assertThrows(IllegalArgumentException.class,
                () -> workspaceGitService.countCommitsBehind(workspaceGitLocation, "HEAD~1"));
        assertThrows(IllegalArgumentException.class,
                () -> workspaceGitService.mergeDefaultBranchIntoCurrent(workspaceGitLocation, "refs/heads/main", MEMBER));
    }
}
