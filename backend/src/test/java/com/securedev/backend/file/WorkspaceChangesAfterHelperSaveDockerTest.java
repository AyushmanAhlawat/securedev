package com.securedev.backend.file;

import com.securedev.backend.git.GitChangedFile;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * W-B1: a file saved through the file API (the helper writes inside the container as uid 1000, by an atomic
 * replace) must show in the workspace changes that git reads on the host — the path GET …/changes takes.
 */
@EnabledIf("com.securedev.backend.file.FileHelperContainerFixture#nativeImageUnderTest")
class WorkspaceChangesAfterHelperSaveDockerTest {

    private FileHelperContainerFixture fixture;
    private WorkspaceGitService workspaceGitService;
    private WorkspaceGitLocation gitLocation;

    @BeforeEach
    void containerOnARealWorkTree() throws IOException {
        fixture = new FileHelperContainerFixture(null);
        LocalGitTestRepository remote = new LocalGitTestRepository(fixture.testRoot.resolve("remote"), "acme/payflow",
                fixture.testRoot.resolve("author"));
        remote.pushFile("src/App.java", "class App {}\n");
        workspaceGitService = LocalGitTestRepository.workspaceGitServiceForRemote(
                fixture.testRoot.resolve("remote").toUri().toString().replaceAll("/?$", "/"));
        gitLocation = new WorkspaceGitLocation(fixture.testRoot.resolve("stores").resolve(fixture.workspaceId + ".git"),
                fixture.workTree);
        workspaceGitService.cloneWorkspaceFromMirror(remote.bareRepositoryPath(), "main", "acme/payflow", gitLocation, null);
    }

    @AfterEach
    void removeContainer() throws IOException {
        fixture.close();
    }

    @Test
    void aSavedFileIsListedAsModified() {
        fixture.contentService.saveFileContent(fixture.workspaceId, "src/App.java", "class App { int x; }\n", null);
        assertEquals(List.of("src/App.java MODIFIED"), changes());
    }

    @Test
    void aSameSizeEditRightAfterCheckoutIsListedToo() {
        fixture.contentService.saveFileContent(fixture.workspaceId, "src/App.java", "class Bpp {}\n", null);
        assertEquals(List.of("src/App.java MODIFIED"), changes());
    }

    @Test
    void aCreatedFileIsListedAsNew() {
        fixture.creationService.createFile(fixture.workspaceId, "src/New.java", "class New {}\n");
        assertEquals(List.of("src/New.java UNTRACKED"), changes());
    }

    private List<String> changes() {
        return workspaceGitService.listChangedFiles(gitLocation).stream()
                .map((GitChangedFile changed) -> changed.path() + " " + changed.changeType())
                .toList();
    }
}
