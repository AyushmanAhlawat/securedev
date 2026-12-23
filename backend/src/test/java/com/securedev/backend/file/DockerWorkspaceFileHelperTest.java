package com.securedev.backend.file;

import com.securedev.backend.file.dto.FileContentResponse;
import com.securedev.backend.file.dto.FileNode;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.function.Executable;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature C2: list, read, save and create through the real file helper in a real container (owner, whole project),
 * with the same answers as the API. Links of every kind never lead outside /workspace; writes never follow a link.
 */
@EnabledIf("com.securedev.backend.file.FileHelperContainerFixture#nativeImageUnderTest")
class DockerWorkspaceFileHelperTest {

    private FileHelperContainerFixture fixture;

    @BeforeEach
    void containerWithWorkTree() throws IOException {
        fixture = new FileHelperContainerFixture(null);
        Files.createDirectories(fixture.workTree.resolve("src"));
        Files.writeString(fixture.workTree.resolve("src/App.java"), "class App {}\n");
        Files.writeString(fixture.workTree.resolve("README.md"), "readme\n");
    }

    @AfterEach
    void removeContainer() throws IOException {
        fixture.close();
    }

    @Test
    void everyOperationGivesTheApiAnswers() throws IOException {
        String workspaceId = fixture.workspaceId;
        assertEquals(List.of("src:DIRECTORY", "README.md:FILE"), fixture.listService.listFiles(workspaceId, "").stream()
                .map(node -> node.name() + ":" + node.type()).toList());

        FileContentResponse opened = fixture.contentService.readFileContent(workspaceId, "src/App.java");
        assertEquals("class App {}\n", opened.content());
        assertEquals(FileContentVersions.versionOf("class App {}\n"), opened.version());

        // (b) the ETag a GET gave is what the helper checks for If-Match, and its new hash is today's ETag format.
        FileContentResponse saved = fixture.contentService.saveFileContent(workspaceId, "src/App.java", "v2\n",
                opened.version());
        assertEquals(FileContentVersions.versionOf("v2\n"), saved.version());
        assertEquals("v2\n", Files.readString(fixture.workTree.resolve("src/App.java")));
        assertStatus(409, () -> fixture.contentService.saveFileContent(workspaceId, "src/App.java", "v3\n",
                opened.version()));
        assertEquals("v2\n", Files.readString(fixture.workTree.resolve("src/App.java")));

        FileContentResponse created = fixture.creationService.createFile(workspaceId, "src/a/b/new.js", "x\n");
        assertEquals(FileContentVersions.versionOf("x\n"), created.version());
        assertEquals("rw-r--r--", permissionsOf(fixture.workTree.resolve("src/a/b/new.js")));
        assertEquals("rwxr-xr-x", permissionsOf(fixture.workTree.resolve("src/a")));
        FileNode folder = fixture.creationService.createFolder(workspaceId, "docs/guides");
        assertEquals("docs/guides", folder.path());
        assertEquals("rwxr-xr-x", permissionsOf(fixture.workTree.resolve("docs/guides")));

        assertStatus(409, () -> fixture.creationService.createFile(workspaceId, "src/App.java", "again"));
        assertStatus(409, () -> fixture.creationService.createFolder(workspaceId, "docs"));
        assertStatus(409, () -> fixture.creationService.createFile(workspaceId, "README.md/inside.txt", "x"));
        assertStatus(404, () -> fixture.contentService.readFileContent(workspaceId, "src/Missing.java"));
        assertStatus(404, () -> fixture.contentService.saveFileContent(workspaceId, "src/Missing.java", "x", null));
        assertStatus(400, () -> fixture.contentService.readFileContent(workspaceId, "src"));
        assertStatus(400, () -> fixture.listService.listFiles(workspaceId, "README.md"));
        Files.write(fixture.workTree.resolve("big.log"), new byte[FileContentRules.MAX_TEXT_BYTES + 1]);
        assertStatus(413, () -> fixture.contentService.readFileContent(workspaceId, "big.log"));
    }

    /** (a) atomic: a new file renamed over the old one, the old mode kept, no temporary file left behind. */
    @Test
    void saveReplacesTheFileAtomicallyAndKeepsItsMode() throws IOException {
        Path file = fixture.workTree.resolve("src/App.java");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        Object inodeBefore = Files.readAttributes(file, "unix:ino").get("ino");

        fixture.contentService.saveFileContent(fixture.workspaceId, "src/App.java", "saved\n", null);

        assertEquals("saved\n", Files.readString(file));
        assertEquals("rw-------", permissionsOf(file));
        assertNotEquals(inodeBefore, Files.readAttributes(file, "unix:ino").get("ino"), "a new file took its place");
        assertStatus(409, () -> fixture.contentService.saveFileContent(fixture.workspaceId, "src/App.java", "x",
                "0".repeat(64)));
        try (Stream<Path> entries = Files.list(fixture.workTree.resolve("src"))) {
            assertEquals(List.of("App.java"), entries.map(entry -> entry.getFileName().toString()).toList());
        }
    }

    @Test
    void linksNeverLeadOutsideTheWorkspaceAndWritesNeverFollowOne() throws IOException {
        String workspaceId = fixture.workspaceId;
        Path canary = Files.writeString(fixture.outsideFolder.resolve("canary.txt"), "host-only-content");
        Path workTree = fixture.workTree;
        // Absolute host path, a relative escape, and writable places inside the container (tmpfs, cache, /proc).
        Files.createSymbolicLink(workTree.resolve("host-file"), canary);
        Files.createSymbolicLink(workTree.resolve("escape"), Path.of("../../outside"));
        Files.createSymbolicLink(workTree.resolve("tmp"), Path.of("/tmp"));
        Files.createSymbolicLink(workTree.resolve("cache"), Path.of("/home/dev/.cache"));
        Files.createSymbolicLink(workTree.resolve("proc-root"), Path.of("/proc/self/root"));
        // Inside the workspace: reads follow it (and report where they ended), writes never do.
        Files.createSymbolicLink(workTree.resolve("src-link"), Path.of("src"));

        for (String linked : List.of("host-file", "escape/canary.txt", "tmp", "cache", "proc-root/etc/hostname")) {
            int status = statusOf(() -> fixture.contentService.readFileContent(workspaceId, linked));
            assertTrue(status == 400 || status == 404, linked + " gave " + status);
        }
        assertEquals("src/App.java", fixture.contentService.readFileContent(workspaceId, "src-link/App.java").path());
        assertEquals(List.of("src/App.java"), fixture.listService.listFiles(workspaceId, "src-link").stream()
                .map(FileNode::path).toList());

        String linkMessage = "This path goes through a link; edit it in the terminal";
        assertEquals(linkMessage, messageOf(() -> fixture.contentService.saveFileContent(workspaceId,
                "src-link/App.java", "x", null)));
        assertEquals(linkMessage, messageOf(() -> fixture.creationService.createFile(workspaceId, "src-link/new.js",
                "x")));
        assertEquals(linkMessage, messageOf(() -> fixture.creationService.createFile(workspaceId, "tmp/new.js", "x")));
        assertEquals(linkMessage, messageOf(() -> fixture.creationService.createFolder(workspaceId, "cache/new")));
        assertEquals(linkMessage, messageOf(() -> fixture.contentService.saveFileContent(workspaceId, "host-file",
                "x", null)));
        assertEquals(409, statusOf(() -> fixture.creationService.createFile(workspaceId, "escape", "x")),
                "a link is an existing name, never replaced");

        assertEquals("host-only-content", Files.readString(canary));
        try (Stream<Path> outside = Files.list(fixture.outsideFolder)) {
            assertEquals(1, outside.count(), "nothing new outside the workspace");
        }
        assertEquals("class App {}\n", Files.readString(workTree.resolve("src/App.java")));
        assertEquals("none", fixture.inContainer("test -e /tmp/new.js -o -e /home/dev/.cache/new && echo found"
                + " || echo none", Duration.ofSeconds(10)).output().strip(), "nothing written to /tmp or the cache");
    }

    /** Folder member: a link inside the share to a file outside it is refused after the helper resolved it. */
    @Test
    void aMembersLinkToAFileOutsideTheShareIsRefused() throws IOException {
        try (FileHelperContainerFixture memberFixture = new FileHelperContainerFixture("src")) {
            Files.createDirectories(memberFixture.workTree.resolve("src"));
            Files.writeString(memberFixture.workTree.resolve("README.md"), "readme\n");
            Files.createSymbolicLink(memberFixture.workTree.resolve("src/sneaky"), Path.of("../README.md"));

            assertStatus(403, () -> memberFixture.contentService.readFileContent(memberFixture.workspaceId, "src/sneaky"));
        }
    }

    /** (e) cost per operation through docker-java, and the first operation on a stopped container. */
    @Test
    void renameMovesWithoutReplacingAndNeverMovesALink() throws IOException {
        Path workTree = fixture.workTree;
        Files.createDirectories(workTree.resolve("src/lib"));
        Files.writeString(workTree.resolve("src/lib/a.js"), "a");
        Files.writeString(workTree.resolve("src/b.js"), "b");

        assertEquals("src/lib2", fixture.renameDeleteService.renamePath(fixture.workspaceId, "src/lib", "src/lib2").path());
        assertEquals("a", Files.readString(workTree.resolve("src/lib2/a.js")));
        assertEquals(FileType.FILE, fixture.renameDeleteService.renamePath(fixture.workspaceId, "src/b.js", "src/lib2/b.js").type());
        Files.writeString(workTree.resolve("src/c.js"), "c");
        assertStatus(409, () -> fixture.renameDeleteService.renamePath(fixture.workspaceId, "src/c.js", "src/lib2/a.js"));
        assertEquals("a", Files.readString(workTree.resolve("src/lib2/a.js")), "never replaced");
        assertStatus(404, () -> fixture.renameDeleteService.renamePath(fixture.workspaceId, "src/c.js", "src/none/c.js"));
        assertStatus(409, () -> fixture.renameDeleteService.renamePath(fixture.workspaceId, "src/c.js", "src/App.java/c.js"));

        Files.createSymbolicLink(workTree.resolve("src/link"), fixture.outsideFolder);
        assertStatus(400, () -> fixture.renameDeleteService.renamePath(fixture.workspaceId, "src/link", "src/moved"));
        assertStatus(400, () -> fixture.renameDeleteService.renamePath(fixture.workspaceId, "src/c.js", "src/link/c.js"));
        assertTrue(Files.isSymbolicLink(workTree.resolve("src/link")));
        try (Stream<Path> outside = Files.list(fixture.outsideFolder)) {
            assertEquals(0, outside.count());
        }
    }

    @Test
    void deleteRemovesThroughDirectoryHandlesAndNeverFollowsALink() throws IOException {
        Path workTree = fixture.workTree;
        Files.writeString(fixture.outsideFolder.resolve("keep.txt"), "host-only-content");
        Files.createDirectories(workTree.resolve("src/old/deep"));
        Files.writeString(workTree.resolve("src/old/a.js"), "a");
        Files.writeString(workTree.resolve("src/old/deep/b.js"), "b");
        Files.createSymbolicLink(workTree.resolve("src/old/deep/escape"), fixture.outsideFolder);
        Files.createDirectories(workTree.resolve("src/empty"));

        assertStatus(409, () -> fixture.renameDeleteService.deletePath(fixture.workspaceId, "src/old", false));
        // More entries than allowed: nothing is removed.
        assertEquals(WorkspaceFileHelperException.Outcome.TOO_MANY_ENTRIES, assertThrows(WorkspaceFileHelperException.class,
                () -> fixture.fileHelper.deletePath(contextOf(), "src/old", true, 3))
                .outcome());
        assertTrue(Files.exists(workTree.resolve("src/old/deep/b.js")));

        assertEquals(5, fixture.renameDeleteService.deletePath(fixture.workspaceId, "src/old", true).removedEntries());
        assertFalse(Files.exists(workTree.resolve("src/old"), LinkOption.NOFOLLOW_LINKS));
        assertEquals("host-only-content", Files.readString(fixture.outsideFolder.resolve("keep.txt")), "the link was not followed");
        assertEquals(1, fixture.renameDeleteService.deletePath(fixture.workspaceId, "src/empty", false).removedEntries());
        assertEquals(FileType.FILE, fixture.renameDeleteService.deletePath(fixture.workspaceId, "src/App.java", false).type());
        assertStatus(404, () -> fixture.renameDeleteService.deletePath(fixture.workspaceId, "src/App.java", false));

        Files.createSymbolicLink(workTree.resolve("src/link"), fixture.outsideFolder);
        assertStatus(400, () -> fixture.renameDeleteService.deletePath(fixture.workspaceId, "src/link", true));
        assertStatus(400, () -> fixture.renameDeleteService.deletePath(fixture.workspaceId, "src/link/keep.txt", false));
        assertEquals("host-only-content", Files.readString(fixture.outsideFolder.resolve("keep.txt")));
    }

    private WorkspaceAccessContext contextOf() {
        return new WorkspaceAccessContext(fixture.workspaceId, fixture.workTree,
                new com.securedev.backend.project.ProjectAccessGrant(1L, 1L, com.securedev.backend.project.ProjectMemberRole.OWNER, null));
    }

    @Test
    void measureOperationCosts() throws IOException {
        String workspaceId = fixture.workspaceId;
        int runs = 20;
        List<String> lines = new ArrayList<>();
        lines.add(measure("list", runs, () -> fixture.listService.listFiles(workspaceId, "src")));
        lines.add(measure("read", runs, () -> fixture.contentService.readFileContent(workspaceId, "src/App.java")));
        lines.add(measure("save", runs, () -> fixture.contentService.saveFileContent(workspaceId, "src/App.java",
                "content\n", null)));
        int[] next = {0};
        lines.add(measure("create", runs, () -> fixture.creationService.createFile(workspaceId,
                "measure/file-" + next[0]++ + ".txt", "x\n")));
        Files.writeString(fixture.workTree.resolve("big.json"), "x".repeat(4 * 1024 * 1024));
        lines.add(measure("read 4 MB", 5, () -> fixture.contentService.readFileContent(workspaceId, "big.json")));

        fixture.runtime.stopContainer(fixture.containerId);
        long started = System.nanoTime();
        fixture.contentService.readFileContent(workspaceId, "src/App.java");
        lines.add(String.format("first read on a stopped container: %d ms (container start + read)",
                (System.nanoTime() - started) / 1_000_000));
        lines.forEach(line -> System.out.println("C2 measure (" + FileHelperContainerFixture.imageName() + "): " + line));
    }

    private static String measure(String operation, int runs, Supplier<?> call) {
        List<Long> millis = new ArrayList<>();
        call.get(); // warm-up
        for (int run = 0; run < runs; run++) {
            long started = System.nanoTime();
            call.get();
            millis.add((System.nanoTime() - started) / 1_000_000);
        }
        Collections.sort(millis);
        return String.format("%s: median %d ms, p90 %d ms (%d runs)", operation, millis.get(runs / 2),
                millis.get(Math.max(0, (int) Math.ceil(runs * 0.9) - 1)), runs);
    }

    private static String permissionsOf(Path path) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
    }

    private static void assertStatus(int expectedStatus, Executable call) {
        ResponseStatusException answer = assertThrows(ResponseStatusException.class, call);
        assertEquals(expectedStatus, answer.getStatusCode().value(), answer.getReason());
    }

    private static int statusOf(Supplier<?> call) {
        try {
            call.get();
            return 200;
        } catch (ResponseStatusException answer) {
            return answer.getStatusCode().value();
        }
    }

    private static String messageOf(Supplier<?> call) {
        ResponseStatusException answer = assertThrows(ResponseStatusException.class, call::get);
        assertFalse(answer.getStatusCode().is5xxServerError(), answer.getReason());
        return answer.getReason();
    }
}
