package com.securedev.backend.git;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceGitServiceImplTest {

    private static final String FAKE_REPOSITORY_ACCESS_TOKEN = "ghs_fakeTokenForUnitTestOnly";

    @TempDir
    Path temporaryDirectory;

    /** Checks the built command only; git is never started. */
    @Test
    void gitProcessPutsTheTokenOnlyInItsEnvironment() {
        List<String> gitCommand = List.of("git", "clone", "--mirror", "--",
                "https://github.com/acme/demo-repo.git", "/tmp/securedev-test-mirror");
        ProcessBuilder gitProcessBuilder = GitCommandRunner.buildGitProcess(gitCommand, FAKE_REPOSITORY_ACCESS_TOKEN);

        String encodedToken = Base64.getEncoder().encodeToString(
                ("x-access-token:" + FAKE_REPOSITORY_ACCESS_TOKEN).getBytes(StandardCharsets.UTF_8));

        // Plain URL: no user:token@ credentials, and the arguments are exactly what we passed.
        assertEquals(gitCommand, gitProcessBuilder.command());
        for (String gitArgument : gitProcessBuilder.command()) {
            assertFalse(gitArgument.contains(FAKE_REPOSITORY_ACCESS_TOKEN), "token found in git args");
            assertFalse(gitArgument.contains(encodedToken), "encoded token found in git args");
            assertFalse(gitArgument.contains("@github.com"), "credentials found in clone URL");
            assertFalse(gitArgument.toLowerCase(Locale.ROOT).contains("extraheader"), "auth header passed as an argument");
        }

        // The token travels only through a one-command env setting (never .git/config),
        // after the entries that switch off credential helpers and askpass.
        Map<String, String> gitEnvironment = gitProcessBuilder.environment();
        assertLockedDownGitEnvironment(gitEnvironment);
        assertEquals("3", gitEnvironment.get("GIT_CONFIG_COUNT"));
        assertEquals("http.https://github.com/.extraheader", gitEnvironment.get("GIT_CONFIG_KEY_2"));
        assertEquals("AUTHORIZATION: basic " + encodedToken, gitEnvironment.get("GIT_CONFIG_VALUE_2"));

        // Local commands (no token) are locked down the same way, just without the header.
        Map<String, String> localGitEnvironment =
                GitCommandRunner.buildGitProcess(List.of("git", "status"), null).environment();
        assertLockedDownGitEnvironment(localGitEnvironment);
        assertEquals("2", localGitEnvironment.get("GIT_CONFIG_COUNT"));
        assertFalse(localGitEnvironment.containsKey("GIT_CONFIG_KEY_2"));
    }

    /** A caller's extra env can't point git at another repository; only the workspace location sets it. */
    @Test
    void gitDirAndWorkTreeComeOnlyFromTheWorkspaceLocation() {
        Map<String, String> smuggledEnvironment = Map.of("GIT_DIR", "/tmp/evil.git", "GIT_WORK_TREE", "/tmp/evil",
                "GIT_INDEX_FILE", "/tmp/evil-index");
        Map<String, String> noLocationEnvironment = GitCommandRunner.buildGitProcess(
                List.of("git", "status"), null, smuggledEnvironment, null).environment();
        assertFalse(noLocationEnvironment.containsKey("GIT_DIR"));
        assertFalse(noLocationEnvironment.containsKey("GIT_WORK_TREE"));
        assertFalse(noLocationEnvironment.containsKey("GIT_INDEX_FILE"));

        WorkspaceGitLocation workspaceGitLocation = workspaceGitLocationIn(temporaryDirectory, "ws-env-location");
        Map<String, String> workspaceEnvironment = GitCommandRunner.buildGitProcess(
                List.of("git", "status"), null, smuggledEnvironment, workspaceGitLocation).environment();
        assertEquals(workspaceGitLocation.gitStorePath().toString(), workspaceEnvironment.get("GIT_DIR"));
        assertEquals(workspaceGitLocation.workTreePath().toString(), workspaceEnvironment.get("GIT_WORK_TREE"));
        assertFalse(workspaceEnvironment.containsKey("GIT_INDEX_FILE"));
        assertLockedDownGitEnvironment(workspaceEnvironment);
    }

    /** Real clone (mirror), fetch (mirror refresh) and push each run with git's own config and helpers off. */
    @Test
    void cloneFetchAndPushRunWithLockedDownEnvironment() throws IOException {
        Path remoteRoot = temporaryDirectory.resolve("remote");
        LocalGitTestRepository remoteRepository = new LocalGitTestRepository(
                remoteRoot, "acme/demo-repo", temporaryDirectory.resolve("author-work-tree"));
        String remoteUrlPrefix = remoteRoot.toUri().toString();
        RepositoryMirrorServiceImpl repositoryMirrorService = new RepositoryMirrorServiceImpl(
                temporaryDirectory.resolve("git-mirrors"), Duration.ZERO, remoteUrlPrefix);
        WorkspaceGitService workspaceGitService = LocalGitTestRepository.workspaceGitServiceForRemote(remoteUrlPrefix);
        WorkspaceGitLocation workspaceGitLocation = workspaceGitLocationIn(temporaryDirectory, "ws-env");

        Map<String, Map<String, String>> environmentByGitSubcommand = new ConcurrentHashMap<>();
        GitCommandRunner.gitProcessObserverForTests = gitProcessBuilder -> {
            List<String> gitCommand = gitProcessBuilder.command();
            if (String.join(" ", gitCommand).contains(temporaryDirectory.toString())) {
                for (String networkSubcommand : List.of("clone", "fetch", "push")) {
                    if (gitCommand.contains(networkSubcommand)) {
                        // First "clone" is the mirror clone from the remote (the workspace clone after it is local).
                        environmentByGitSubcommand.putIfAbsent(networkSubcommand, Map.copyOf(gitProcessBuilder.environment()));
                    }
                }
            }
        };
        try {
            Path repositoryMirrorPath = repositoryMirrorService.ensureFreshRepositoryMirror(
                    7L, "acme/demo-repo", FAKE_REPOSITORY_ACCESS_TOKEN);
            remoteRepository.pushNewCommit();
            repositoryMirrorService.ensureFreshRepositoryMirror(7L, "acme/demo-repo", FAKE_REPOSITORY_ACCESS_TOKEN);

            workspaceGitService.cloneWorkspaceFromMirror(repositoryMirrorPath, "main", "acme/demo-repo",
                    workspaceGitLocation, null);
            workspaceGitService.createBranch(workspaceGitLocation, "securedev/octocat/env", "main");
            Files.writeString(workspaceGitLocation.workTreePath().resolve("README.md"), "env check\n");
            workspaceGitService.commit(workspaceGitLocation, "Env check", List.of("README.md"),
                    new GitCommitAuthor("octocat", "583231+octocat@users.noreply.github.com"));
            workspaceGitService.push(workspaceGitLocation, "acme/demo-repo", "securedev/octocat/env",
                    FAKE_REPOSITORY_ACCESS_TOKEN);
        } finally {
            GitCommandRunner.gitProcessObserverForTests = null;
        }

        assertEquals(Set.of("clone", "fetch", "push"), environmentByGitSubcommand.keySet());
        environmentByGitSubcommand.forEach((gitSubcommand, gitEnvironment) -> {
            assertLockedDownGitEnvironment(gitEnvironment);
            assertEquals("3", gitEnvironment.get("GIT_CONFIG_COUNT"), gitSubcommand + " should carry the token header");
        });
    }

    private static void assertLockedDownGitEnvironment(Map<String, String> gitEnvironment) {
        assertEquals("credential.helper", gitEnvironment.get("GIT_CONFIG_KEY_0"));
        assertEquals("", gitEnvironment.get("GIT_CONFIG_VALUE_0"));
        assertEquals("core.askPass", gitEnvironment.get("GIT_CONFIG_KEY_1"));
        assertEquals("", gitEnvironment.get("GIT_CONFIG_VALUE_1"));
        assertEquals("1", gitEnvironment.get("GIT_CONFIG_NOSYSTEM"));
        assertEquals("/dev/null", gitEnvironment.get("GIT_CONFIG_GLOBAL"));
        assertEquals("0", gitEnvironment.get("GIT_TERMINAL_PROMPT"));
        assertEquals(GitIsolatedHome.getGitHomeDirectoryPath().toString(), gitEnvironment.get("HOME"));
        assertFalse(gitEnvironment.get("HOME").equals(System.getProperty("user.home")), "real home must not be used");
        assertFalse(gitEnvironment.containsKey("GIT_ASKPASS"));
        assertFalse(gitEnvironment.containsKey("SSH_ASKPASS"));
        assertFalse(gitEnvironment.containsKey("GIT_CONFIG_PARAMETERS"));
    }

    /** Feature H layout: files in the work tree, git data only in the separate store. */
    @Test
    void cloneWorkspaceFromMirrorUsesNoTokenAndLeavesNoGitEntryInTheWorkTree() throws IOException {
        LocalGitTestRepository mirrorStandIn = new LocalGitTestRepository(
                temporaryDirectory.resolve("git-mirrors"), "acme/demo-repo", temporaryDirectory.resolve("author-work-tree"));
        WorkspaceGitLocation workspaceGitLocation = workspaceGitLocationIn(temporaryDirectory, "ws-test");
        Path workspaceDirectoryPath = workspaceGitLocation.workTreePath();

        new WorkspaceGitServiceImpl().cloneWorkspaceFromMirror(
                mirrorStandIn.bareRepositoryPath(), "main", "acme/demo-repo", workspaceGitLocation, null);

        assertTrue(Files.exists(workspaceDirectoryPath.resolve("README.md")));
        assertFalse(Files.exists(workspaceDirectoryPath.resolve(".git"), LinkOption.NOFOLLOW_LINKS),
                "no .git file or folder in the work tree");
        assertTrue(Files.isRegularFile(workspaceGitLocation.gitStorePath().resolve("HEAD")), "git store exists");
        assertEquals("https://github.com/acme/demo-repo.git",
                LocalGitTestRepository.runGitInWorkspace(workspaceGitLocation, "remote", "get-url", "origin"));
        String workspaceGitConfig = Files.readString(workspaceGitLocation.gitStorePath().resolve("config"));
        assertFalse(workspaceGitConfig.toLowerCase(Locale.ROOT).contains("extraheader"));
        assertFalse(workspaceGitConfig.contains("x-access-token"));
        assertFalse(workspaceGitConfig.contains(mirrorStandIn.bareRepositoryPath().toString()),
                "server mirror path must not leak into the workspace config");
    }

    /** Feature I2: installed packages are never a change and can never be committed. */
    @Test
    void cloneExcludesNodeModulesAtAnyDepthAndTheExcludeIsWrittenOnce() throws IOException {
        LocalGitTestRepository mirrorStandIn = new LocalGitTestRepository(
                temporaryDirectory.resolve("git-mirrors"), "acme/demo-repo", temporaryDirectory.resolve("author-work-tree"));
        WorkspaceGitLocation workspaceGitLocation = workspaceGitLocationIn(temporaryDirectory, "ws-nm");
        WorkspaceGitServiceImpl workspaceGitService = new WorkspaceGitServiceImpl();
        workspaceGitService.cloneWorkspaceFromMirror(
                mirrorStandIn.bareRepositoryPath(), "main", "acme/demo-repo", workspaceGitLocation, null);
        Path workTree = workspaceGitLocation.workTreePath();
        Files.createDirectories(workTree.resolve("node_modules/express"));
        Files.writeString(workTree.resolve("node_modules/express/index.js"), "x");
        Files.createDirectories(workTree.resolve("frontend/node_modules/.bin"));
        Files.writeString(workTree.resolve("frontend/node_modules/.bin/vite"), "x");
        Files.writeString(workTree.resolve("frontend-notes.md"), "mine");

        assertEquals(List.of("frontend-notes.md"),
                workspaceGitService.listChangedFiles(workspaceGitLocation).stream().map(GitChangedFile::path).toList());
        workspaceGitService.excludeDependencyFolders(workspaceGitLocation);
        workspaceGitService.excludeDependencyFolders(workspaceGitLocation);
        String excludeFile = Files.readString(workspaceGitLocation.gitStorePath().resolve("info/exclude"));
        assertEquals(1, excludeFile.lines().filter(line -> line.equals("node_modules/")).count(), excludeFile);
    }

    @Test
    void commitAndPushOwnBranchReachRemoteWithoutTokenOnDisk() throws IOException {
        Path remoteRoot = temporaryDirectory.resolve("remote");
        LocalGitTestRepository remoteRepository = new LocalGitTestRepository(
                remoteRoot, "acme/demo-repo", temporaryDirectory.resolve("author-work-tree"));
        WorkspaceGitService workspaceGitService =
                LocalGitTestRepository.workspaceGitServiceForRemote(remoteRoot.toUri().toString());
        WorkspaceGitLocation workspaceGitLocation = workspaceGitLocationIn(temporaryDirectory, "ws-push");
        workspaceGitService.cloneWorkspaceFromMirror(
                remoteRepository.bareRepositoryPath(), "main", "acme/demo-repo", workspaceGitLocation, null);
        String branchName = "securedev/octocat/f-test";

        workspaceGitService.createBranch(workspaceGitLocation, branchName, "main");
        assertEquals(branchName, workspaceGitService.getCurrentBranchName(workspaceGitLocation));
        assertTrue(workspaceGitService.hasLocalBranch(workspaceGitLocation, branchName));
        assertFalse(workspaceGitService.hasLocalBranch(workspaceGitLocation, "securedev/octocat"));

        Files.writeString(workspaceGitLocation.workTreePath().resolve("README.md"), "edited in SecureDev\n");
        assertEquals(List.of(new GitChangedFile("README.md", null, GitChangeType.MODIFIED)),
                workspaceGitService.listChangedFiles(workspaceGitLocation));
        assertTrue(workspaceGitService.diff(workspaceGitLocation, List.of("README.md"))
                .diffText().contains("+edited in SecureDev"));

        String commitSha = workspaceGitService.commit(workspaceGitLocation, "Edit README", List.of("README.md"),
                new GitCommitAuthor("octocat", "583231+octocat@users.noreply.github.com"));
        assertTrue(workspaceGitService.listChangedFiles(workspaceGitLocation).isEmpty());

        workspaceGitService.push(workspaceGitLocation, "acme/demo-repo", branchName, FAKE_REPOSITORY_ACCESS_TOKEN);

        Path bareRepositoryPath = remoteRepository.bareRepositoryPath();
        assertEquals(commitSha, LocalGitTestRepository.runGit(bareRepositoryPath, "rev-parse", "refs/heads/" + branchName));
        assertEquals("octocat <583231+octocat@users.noreply.github.com>|SecureDev <securedev@users.noreply.github.com>",
                LocalGitTestRepository.runGit(bareRepositoryPath, "log", "-1", "--format=%an <%ae>|%cn <%ce>",
                        "refs/heads/" + branchName));
        assertTrue(workspaceGitService.remoteBranchExists("acme/demo-repo", branchName, FAKE_REPOSITORY_ACCESS_TOKEN));
        assertFalse(workspaceGitService.remoteBranchExists("acme/demo-repo", "securedev/octocat/missing",
                FAKE_REPOSITORY_ACCESS_TOKEN));

        // Push URL was only an argument: config unchanged, no token anywhere in the git store or work tree.
        String workspaceGitConfig = Files.readString(workspaceGitLocation.gitStorePath().resolve("config"));
        assertEquals("https://github.com/acme/demo-repo.git",
                LocalGitTestRepository.runGitInWorkspace(workspaceGitLocation, "remote", "get-url", "origin"));
        assertFalse(workspaceGitConfig.toLowerCase(Locale.ROOT).contains("extraheader"));
        assertFalse(workspaceGitConfig.contains("file:"), "push URL must not be saved");
        assertNoFileContains(workspaceGitLocation.gitStorePath(), FAKE_REPOSITORY_ACCESS_TOKEN);
        assertNoFileContains(workspaceGitLocation.workTreePath(), FAKE_REPOSITORY_ACCESS_TOKEN);
        assertFalse(Files.exists(workspaceGitLocation.workTreePath().resolve(".git"), LinkOption.NOFOLLOW_LINKS));
    }

    /** A folder member's workspace holds only the shared folder on disk (not even top-level files). */
    @Test
    void sparseCloneWritesOnlyTheSharedFolderAndCommitsInsideIt() throws IOException {
        Path remoteRoot = temporaryDirectory.resolve("remote");
        LocalGitTestRepository remoteRepository = new LocalGitTestRepository(
                remoteRoot, "acme/demo-repo", temporaryDirectory.resolve("author-work-tree"));
        remoteRepository.pushFile("src/App.java", "class App {}\n");
        remoteRepository.pushFile("docs/secret-plan.md", "not shared\n");
        WorkspaceGitService workspaceGitService =
                LocalGitTestRepository.workspaceGitServiceForRemote(remoteRoot.toUri().toString());
        WorkspaceGitLocation workspaceGitLocation = workspaceGitLocationIn(temporaryDirectory, "ws-sparse");

        workspaceGitService.cloneWorkspaceFromMirror(
                remoteRepository.bareRepositoryPath(), "main", "acme/demo-repo", workspaceGitLocation, "src");

        try (Stream<Path> workTreeEntries = Files.list(workspaceGitLocation.workTreePath())) {
            assertEquals(List.of("src"), workTreeEntries.map(path -> path.getFileName().toString()).toList(),
                    "only the shared folder is on disk");
        }
        assertTrue(workspaceGitService.listChangedFiles(workspaceGitLocation).isEmpty(),
                "files outside the share are not reported as deleted");

        workspaceGitService.createBranch(workspaceGitLocation, "securedev/member/fix", "main");
        Files.writeString(workspaceGitLocation.workTreePath().resolve("src/App.java"), "class App { int fixed; }\n");
        String commitSha = workspaceGitService.commit(workspaceGitLocation, "Fix", List.of("src/App.java"),
                new GitCommitAuthor("member", "1+member@users.noreply.github.com"));
        // The commit still contains the whole tree: files outside the share were not dropped.
        assertEquals("not shared", LocalGitTestRepository.runGitInWorkspace(workspaceGitLocation,
                "show", commitSha + ":docs/secret-plan.md"));
    }

    @Test
    void sparseCloneAddsBuildFilesAndReapplyAddsAndRemovesThem() throws IOException {
        Path remoteRoot = temporaryDirectory.resolve("remote");
        LocalGitTestRepository remoteRepository = new LocalGitTestRepository(
                remoteRoot, "acme/demo-repo", temporaryDirectory.resolve("author-work-tree"));
        remoteRepository.pushFile("src/App.java", "class App {}\n");
        remoteRepository.pushFile("package.json", "{}\n");
        remoteRepository.pushFile("Cargo.toml", "[package]\n");
        remoteRepository.pushFile("docs/package.json", "not a root file\n");
        WorkspaceGitService workspaceGitService =
                LocalGitTestRepository.workspaceGitServiceForRemote(remoteRoot.toUri().toString());
        WorkspaceGitLocation workspaceGitLocation = workspaceGitLocationIn(temporaryDirectory, "ws-build");

        workspaceGitService.cloneWorkspaceFromMirror(remoteRepository.bareRepositoryPath(), "main", "acme/demo-repo",
                workspaceGitLocation, "src", List.of("package.json"));
        assertEquals(List.of("package.json", "src"), sortedWorkTreeEntries(workspaceGitLocation));

        workspaceGitService.applySparseCheckout(workspaceGitLocation, "src", List.of("Cargo.toml"));
        assertEquals(List.of("Cargo.toml", "src"), sortedWorkTreeEntries(workspaceGitLocation),
                "new build file added, removed one gone, docs/package.json never written");
        assertTrue(workspaceGitService.listChangedFiles(workspaceGitLocation).isEmpty());
        assertFalse(Files.exists(workspaceGitLocation.workTreePath().resolve(".git")));
    }

    private static List<String> sortedWorkTreeEntries(WorkspaceGitLocation workspaceGitLocation) throws IOException {
        try (Stream<Path> workTreeEntries = Files.list(workspaceGitLocation.workTreePath())) {
            return workTreeEntries.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void sparseRootFilePatternMatchesOnlyThatRootFile() {
        assertEquals("/package.json", WorkspaceGitServiceImpl.toSparseRootFilePattern("package.json"));
        assertEquals("/\\!weird\\#name", WorkspaceGitServiceImpl.toSparseRootFilePattern("!weird#name"));
    }

    @Test
    void sparseCheckoutPatternMatchesExactlyTheFolder() {
        assertEquals("/src/", WorkspaceGitServiceImpl.toSparseCheckoutPattern("src"));
        assertEquals("/src/pay ments/", WorkspaceGitServiceImpl.toSparseCheckoutPattern("src/pay ments"));
        assertEquals("/a\\*b\\?\\[c\\]/", WorkspaceGitServiceImpl.toSparseCheckoutPattern("a*b?[c]"));
        assertEquals("/x\\ /", WorkspaceGitServiceImpl.toSparseCheckoutPattern("x "));
    }

    @Test
    void porcelainStatusParsesRenamesAndUntrackedFiles() {
        assertEquals(List.of(
                        new GitChangedFile("README.md", null, GitChangeType.MODIFIED),
                        new GitChangedFile("new name.txt", "old.txt", GitChangeType.RENAMED),
                        new GitChangedFile("notes.md", null, GitChangeType.UNTRACKED),
                        new GitChangedFile("gone.txt", null, GitChangeType.DELETED)),
                WorkspaceGitServiceImpl.parsePorcelainStatus(
                        " M README.md\0R  new name.txt\0old.txt\0?? notes.md\0 D gone.txt\0"));
    }

    private static WorkspaceGitLocation workspaceGitLocationIn(Path rootDirectory, String workspaceId) {
        return new WorkspaceGitLocation(rootDirectory.resolve("git-workspace-stores").resolve(workspaceId + ".git"),
                rootDirectory.resolve("workspaces").resolve(workspaceId));
    }

    private static void assertNoFileContains(Path directoryPath, String secretText) throws IOException {
        try (Stream<Path> filePaths = Files.walk(directoryPath)) {
            for (Path filePath : filePaths.filter(Files::isRegularFile).toList()) {
                assertFalse(new String(Files.readAllBytes(filePath), StandardCharsets.ISO_8859_1).contains(secretText),
                        "secret found in " + directoryPath.relativize(filePath));
            }
        }
    }
}
