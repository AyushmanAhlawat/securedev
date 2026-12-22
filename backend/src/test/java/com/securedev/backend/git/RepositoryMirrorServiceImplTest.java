package com.securedev.backend.git;

import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Uses a local bare repo as the "remote": GitHub is never called. */
class RepositoryMirrorServiceImplTest {

    private static final String GITHUB_REPO_FULL_NAME = "acme/demo-repo";
    private static final String FAKE_REPOSITORY_ACCESS_TOKEN = "ghs_fakeTokenForUnitTestOnly";
    private static final Long SHARED_PROJECT_ID = 7L;

    @TempDir
    Path temporaryDirectory;

    private LocalGitTestRepository remoteRepository;
    private Path mirrorRootDirectory;
    private String remoteUrlPrefix;

    @BeforeEach
    void createRemoteRepository() throws IOException {
        Path remoteRoot = temporaryDirectory.resolve("remote");
        remoteRepository = new LocalGitTestRepository(remoteRoot, GITHUB_REPO_FULL_NAME,
                temporaryDirectory.resolve("author-work-tree"));
        mirrorRootDirectory = temporaryDirectory.resolve("git-mirrors");
        remoteUrlPrefix = remoteRoot.toUri().toString(); // file:///.../remote/
    }

    @Test
    void firstCallClonesAndSecondCallWithinIntervalDoesNotFetch() throws IOException {
        RepositoryMirrorServiceImpl repositoryMirrorService =
                new RepositoryMirrorServiceImpl(mirrorRootDirectory, Duration.ofHours(1), remoteUrlPrefix);
        String firstCommitSha = LocalGitTestRepository.runGit(remoteRepository.bareRepositoryPath(), "rev-parse", "main");

        Path repositoryMirrorPath = repositoryMirrorService.ensureFreshRepositoryMirror(
                SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN);

        assertEquals(mirrorRootDirectory.toAbsolutePath().normalize().resolve("7.git"), repositoryMirrorPath);
        assertEquals("true", LocalGitTestRepository.runGit(repositoryMirrorPath, "rev-parse", "--is-bare-repository"));
        assertEquals(firstCommitSha, LocalGitTestRepository.runGit(repositoryMirrorPath, "rev-parse", "main"));
        assertMirrorConfigHasNoCredentials(repositoryMirrorPath);

        // A new commit on the remote is NOT picked up while the mirror is fresh.
        remoteRepository.pushNewCommit();
        Path sameRepositoryMirrorPath = repositoryMirrorService.ensureFreshRepositoryMirror(
                SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN);

        assertEquals(repositoryMirrorPath, sameRepositoryMirrorPath);
        assertEquals(firstCommitSha, LocalGitTestRepository.runGit(repositoryMirrorPath, "rev-parse", "main"));
        assertFalse(Files.exists(repositoryMirrorPath.resolve("FETCH_HEAD")), "no fetch expected");
    }

    @Test
    void staleMirrorIsFetchedAndStaysFreeOfCredentials() throws IOException {
        RepositoryMirrorServiceImpl repositoryMirrorService =
                new RepositoryMirrorServiceImpl(mirrorRootDirectory, Duration.ZERO, remoteUrlPrefix);
        Path repositoryMirrorPath = repositoryMirrorService.ensureFreshRepositoryMirror(
                SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN);

        String secondCommitSha = remoteRepository.pushNewCommit();
        repositoryMirrorService.ensureFreshRepositoryMirror(
                SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN);

        assertEquals(secondCommitSha, LocalGitTestRepository.runGit(repositoryMirrorPath, "rev-parse", "main"));
        assertTrue(Files.exists(repositoryMirrorPath.resolve("FETCH_HEAD")), "fetch expected");
        assertMirrorConfigHasNoCredentials(repositoryMirrorPath);
        // Only the finished mirror is left: no half-cloned temp folders.
        try (Stream<Path> mirrorRootEntries = Files.list(mirrorRootDirectory)) {
            assertEquals(List.of("7.git"), mirrorRootEntries.map(path -> path.getFileName().toString()).toList());
        }
    }

    /** A webhook push forces a fetch even inside the refresh interval; no mirror yet → nothing is created. */
    @Test
    void forcedRefreshFetchesInsideTheIntervalAndNeverCreatesAMirror() throws IOException {
        RepositoryMirrorServiceImpl repositoryMirrorService =
                new RepositoryMirrorServiceImpl(mirrorRootDirectory, Duration.ofMinutes(5), remoteUrlPrefix);
        assertFalse(repositoryMirrorService.refreshRepositoryMirror(
                SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN));
        assertFalse(Files.exists(mirrorRootDirectory.resolve("7.git")), "a refresh must never clone");

        Path repositoryMirrorPath = repositoryMirrorService.ensureFreshRepositoryMirror(
                SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN);
        String secondCommitSha = remoteRepository.pushNewCommit();
        // Still fresh (5-minute interval): a normal call does not fetch...
        repositoryMirrorService.ensureFreshRepositoryMirror(
                SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN);
        assertFalse(Files.exists(repositoryMirrorPath.resolve("FETCH_HEAD")), "no fetch expected yet");

        // ...but the forced refresh does.
        assertTrue(repositoryMirrorService.refreshRepositoryMirror(
                SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN));
        assertEquals(secondCommitSha, LocalGitTestRepository.runGit(repositoryMirrorPath, "rev-parse", "main"));
        assertMirrorConfigHasNoCredentials(repositoryMirrorPath);
    }

    private static void assertMirrorConfigHasNoCredentials(Path repositoryMirrorPath) throws IOException {
        String mirrorConfig = Files.readString(repositoryMirrorPath.resolve("config"));
        assertFalse(mirrorConfig.contains(FAKE_REPOSITORY_ACCESS_TOKEN), "token in mirror config");
        assertFalse(mirrorConfig.toLowerCase(Locale.ROOT).contains("extraheader"), "auth header in mirror config");
        assertFalse(mirrorConfig.contains("x-access-token"), "credentials in mirror config");
    }

    @Test
    void readsOnlySmallRegularRootFilesOfABranchFromTheMirror() throws IOException {
        RepositoryMirrorServiceImpl repositoryMirrorService =
                new RepositoryMirrorServiceImpl(mirrorRootDirectory, Duration.ofHours(1), remoteUrlPrefix);
        assertFalse(repositoryMirrorService.hasRepositoryMirror(SHARED_PROJECT_ID));
        assertTrue(repositoryMirrorService.readRootFileAtBranch(SHARED_PROJECT_ID, "main", "mise.toml", 1024).isEmpty(),
                "no mirror yet: empty, no clone");
        remoteRepository.pushFile("mise.toml", "[tools]\nnode = \"22\"\n");
        remoteRepository.pushFile("sub/.tool-versions", "node 20\n");
        repositoryMirrorService.ensureFreshRepositoryMirror(
                SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN);

        assertTrue(repositoryMirrorService.hasRepositoryMirror(SHARED_PROJECT_ID));
        assertEquals(Optional.of("[tools]\nnode = \"22\"\n"),
                repositoryMirrorService.readRootFileAtBranch(SHARED_PROJECT_ID, "main", "mise.toml", 1024));
        assertTrue(repositoryMirrorService.readRootFileAtBranch(SHARED_PROJECT_ID, "main", ".tool-versions", 1024)
                .isEmpty(), "only the root: sub/.tool-versions is not read");
        assertTrue(repositoryMirrorService.readRootFileAtBranch(SHARED_PROJECT_ID, "main", "sub", 1024).isEmpty(),
                "a folder is not a file");
        assertThrows(IllegalStateException.class,
                () -> repositoryMirrorService.readRootFileAtBranch(SHARED_PROJECT_ID, "main", "mise.toml", 5));
        for (String badFileName : List.of("sub/.tool-versions", "../x", "..")) {
            assertThrows(IllegalArgumentException.class,
                    () -> repositoryMirrorService.readRootFileAtBranch(SHARED_PROJECT_ID, "main", badFileName, 1024));
        }
        assertThrows(IllegalArgumentException.class,
                () -> repositoryMirrorService.readRootFileAtBranch(SHARED_PROJECT_ID, "--output=x", "mise.toml", 1024));
    }


    /** Feature I3: .securedev/services.yaml; regular files only, never through a link, never "..". */
    @Test
    void readsAFileInAFolderButNeverThroughALink() throws IOException {
        RepositoryMirrorServiceImpl repositoryMirrorService =
                new RepositoryMirrorServiceImpl(mirrorRootDirectory, Duration.ofHours(1), remoteUrlPrefix);
        Path authorWorkTree = temporaryDirectory.resolve("author-work-tree");
        remoteRepository.pushFile(".securedev/services.yaml", "services: []\n");
        remoteRepository.pushFile("secret/real.yaml", "not for services\n");
        java.nio.file.Files.createSymbolicLink(authorWorkTree.resolve("linked"), java.nio.file.Paths.get("secret"));
        java.nio.file.Files.createDirectories(authorWorkTree.resolve("other"));
        java.nio.file.Files.createSymbolicLink(authorWorkTree.resolve("other/services.yaml"),
                java.nio.file.Paths.get("../secret/real.yaml"));
        LocalGitTestRepository.runGit(authorWorkTree, "add", "--", "linked", "other/services.yaml");
        remoteRepository.pushFile("README.md", "links committed\n");
        repositoryMirrorService.ensureFreshRepositoryMirror(
                SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN);

        assertEquals(Optional.of("services: []\n"), repositoryMirrorService.readFileAtBranch(
                SHARED_PROJECT_ID, "main", ".securedev/services.yaml", 1024));
        assertTrue(repositoryMirrorService.readFileAtBranch(SHARED_PROJECT_ID, "main", "linked/real.yaml", 1024).isEmpty(),
                "a linked folder is never followed");
        assertTrue(repositoryMirrorService.readFileAtBranch(SHARED_PROJECT_ID, "main", "other/services.yaml", 1024).isEmpty(),
                "a link is not a file");
        assertTrue(repositoryMirrorService.readFileAtBranch(SHARED_PROJECT_ID, "main", ".securedev", 1024).isEmpty(),
                "a folder is not a file");
        assertThrows(IllegalStateException.class, () -> repositoryMirrorService.readFileAtBranch(
                SHARED_PROJECT_ID, "main", ".securedev/services.yaml", 5), "size limit");
        for (String badPath : List.of("../x", "a/../b", "/etc/passwd", ".git/config", "a//b", "-x/y", "a\\b", "")) {
            assertThrows(IllegalArgumentException.class, () -> repositoryMirrorService.readFileAtBranch(
                    SHARED_PROJECT_ID, "main", badPath, 1024), badPath);
        }
    }

    @Test
    void containsCommitAndListsChangedPathsBetweenCommits() throws IOException {
        RepositoryMirrorServiceImpl repositoryMirrorService =
                new RepositoryMirrorServiceImpl(mirrorRootDirectory, Duration.ofHours(1), remoteUrlPrefix);
        String firstCommit = LocalGitTestRepository.runGit(remoteRepository.bareRepositoryPath(), "rev-parse", "main");
        assertFalse(repositoryMirrorService.containsCommit(SHARED_PROJECT_ID, firstCommit), "no mirror yet");
        String secondCommit = remoteRepository.pushFile("src/App.java", "class App {}\n");
        String thirdCommit = remoteRepository.pushFile("docs/guide.md", "guide\n");
        repositoryMirrorService.ensureFreshRepositoryMirror(SHARED_PROJECT_ID, GITHUB_REPO_FULL_NAME, FAKE_REPOSITORY_ACCESS_TOKEN);

        assertTrue(repositoryMirrorService.containsCommit(SHARED_PROJECT_ID, thirdCommit));
        assertFalse(repositoryMirrorService.containsCommit(SHARED_PROJECT_ID, "f".repeat(40)));
        assertFalse(repositoryMirrorService.containsCommit(SHARED_PROJECT_ID, "0".repeat(40)));
        assertFalse(repositoryMirrorService.containsCommit(SHARED_PROJECT_ID, "--all"));

        GitChangedPathNames changedPaths = repositoryMirrorService.listChangedPathsBetween(SHARED_PROJECT_ID, firstCommit, thirdCommit);
        assertEquals(List.of("docs/guide.md", "src/App.java"), changedPaths.paths().stream().sorted().toList());
        assertFalse(changedPaths.truncated());
        assertEquals(List.of("docs/guide.md"),
                repositoryMirrorService.listChangedPathsBetween(SHARED_PROJECT_ID, secondCommit, thirdCommit).paths());
        assertEquals(List.of("README.md", "docs/guide.md", "src/App.java"), repositoryMirrorService
                .listChangedPathsBetween(SHARED_PROJECT_ID, "0".repeat(40), thirdCommit).paths().stream().sorted().toList(),
                "a created branch: every file");
        assertThrows(IllegalArgumentException.class,
                () -> repositoryMirrorService.listChangedPathsBetween(SHARED_PROJECT_ID, "HEAD", thirdCommit));
        assertFalse(changedPaths.toString().contains("guide"), "toString has counts only");
    }

}
