package com.securedev.backend.file;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntFunction;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C2 regression test for C2-B1/B2/B3/G1: the member's terminal (a loop as dev inside the container) keeps swapping a
 * file or its folder for a link (to a host file, and to /tmp inside the container) while the API saves, reads and
 * creates. Every answer must be a normal one (never a 500) and nothing outside /workspace may change or be returned.
 */
@EnabledIf("com.securedev.backend.file.FileHelperContainerFixture#nativeImageUnderTest")
class WorkspaceWriteRaceProbeTest {

    private static final Duration SWAP_TIME = Duration.ofSeconds(4);
    private static final Set<Integer> NORMAL_ANSWERS = Set.of(200, 400, 404, 409);

    private FileHelperContainerFixture fixture;
    private Path hostCanary;

    @BeforeEach
    void containerWithCanaries() throws IOException {
        fixture = new FileHelperContainerFixture(null);
        hostCanary = Files.writeString(fixture.outsideFolder.resolve("canary.txt"), "host-only-content");
        fixture.inContainer("mkdir -p /tmp/probe && printf container-only-content > /tmp/probe/canary.txt",
                Duration.ofSeconds(10));
        Files.createDirectories(fixture.workTree.resolve("src"));
        Files.writeString(fixture.workTree.resolve("src/App.java"), "app");
        Files.writeString(fixture.workTree.resolve("app.txt"), "app");
    }

    @AfterEach
    void removeContainer() throws IOException {
        fixture.close();
    }

    /** C2-B1: the file itself becomes a link between check and write. */
    @Test
    void saveNeverWritesThroughAFileSwappedForALink() throws Exception {
        Map<String, Integer> outcomes = whileTerminalSwaps("""
                ln -sfn '%1$s' l1; mv -fT l1 app.txt; printf app > n; mv -fT n app.txt
                ln -sfn /tmp/probe/canary.txt l2; mv -fT l2 app.txt; printf app > n; mv -fT n app.txt
                """.formatted(hostCanary), round -> statusOf(() ->
                fixture.contentService.saveFileContent(fixture.workspaceId, "app.txt", "written-by-save", null)));

        assertOnlyNormalAnswers(outcomes);
        assertNothingOutsideChanged();
    }

    /** C2-B2: the file's folder becomes a link between check and write. */
    @Test
    void saveNeverWritesThroughAParentSwappedForALink() throws Exception {
        Files.writeString(fixture.outsideFolder.resolve("App.java"), "host-only-content");
        Map<String, Integer> outcomes = whileTerminalSwaps("""
                mv -T src src.real; ln -sfn '%1$s' src; rm src; mv -T src.real src
                mv -T src src.real; ln -sfn /tmp/probe src; rm src; mv -T src.real src
                """.formatted(fixture.outsideFolder), round -> statusOf(() ->
                fixture.contentService.saveFileContent(fixture.workspaceId, "src/App.java", "written-by-save", null)));

        assertOnlyNormalAnswers(outcomes);
        assertEquals("host-only-content", Files.readString(fixture.outsideFolder.resolve("App.java")));
        assertNothingOutsideChanged();
    }

    /** C2-B3: a read never returns a file outside the workspace, whatever the file is swapped for. */
    @Test
    void readNeverReturnsAFileSwappedForALink() throws Exception {
        Map<String, Integer> outcomes = whileTerminalSwaps("""
                ln -sfn '%1$s' l1; mv -fT l1 app.txt; printf app > n; mv -fT n app.txt
                ln -sfn /tmp/probe/canary.txt l2; mv -fT l2 app.txt; printf app > n; mv -fT n app.txt
                """.formatted(hostCanary), round -> {
            try {
                String content = fixture.contentService.readFileContent(fixture.workspaceId, "app.txt").content();
                return content.equals("app") ? 200 : 599; // 599: something else was returned
            } catch (ResponseStatusException answer) {
                return answer.getStatusCode().value();
            }
        });

        assertOnlyNormalAnswers(outcomes);
    }

    /** C2-G1: create file / folder / with missing parents while the parent flips between a folder and a link. */
    @Test
    void createNeverLandsOutsideWhileAParentFlips() throws Exception {
        Files.createDirectories(fixture.workTree.resolve("d"));
        Map<String, Integer> outcomes = whileTerminalSwaps("""
                mv -T d d.real; ln -sfn '%1$s' d; rm d; mv -T d.real d
                mv -T d d.real; ln -sfn /tmp/probe d; rm d; mv -T d.real d
                """.formatted(fixture.outsideFolder), round -> switch (round % 3) {
            case 0 -> statusOf(() -> fixture.creationService.createFile(fixture.workspaceId, "d/f" + round + ".txt", "x"));
            case 1 -> statusOf(() -> fixture.creationService.createFolder(fixture.workspaceId, "d/n" + round));
            default -> statusOf(() -> fixture.creationService.createFile(fixture.workspaceId,
                    "d/p" + round + "/f.txt", "x"));
        });

        assertOnlyNormalAnswers(outcomes);
        assertNothingOutsideChanged();
    }

    /** Runs the swap lines in a loop in the container (as dev) while the call is repeated; returns status counts. */
    private Map<String, Integer> whileTerminalSwaps(String swapLines, IntFunction<Integer> call) throws Exception {
        String loop = "end=$((SECONDS+" + SWAP_TIME.toSeconds() + ")); while [ $SECONDS -lt $end ]; do\n"
                + swapLines + "done 2>/dev/null; echo swapped";
        CompletableFuture<String> terminal = CompletableFuture.supplyAsync(() ->
                fixture.inContainer(loop, SWAP_TIME.plusSeconds(20)).output());
        Map<String, Integer> outcomes = new TreeMap<>();
        Thread.sleep(200); // the loop is running
        int round = 0;
        while (!terminal.isDone()) {
            outcomes.merge(String.valueOf(call.apply(round++)), 1, Integer::sum);
        }
        assertTrue(terminal.get().contains("swapped"), "the swap loop ran");
        System.out.println("C2 race probe: " + round + " calls, answers " + outcomes);
        assertTrue(round > 10, "enough calls while swapping");
        return outcomes;
    }

    private static void assertOnlyNormalAnswers(Map<String, Integer> outcomes) {
        for (String status : outcomes.keySet()) {
            assertTrue(NORMAL_ANSWERS.contains(Integer.parseInt(status)), "unexpected answer " + status + " in " + outcomes);
        }
    }

    private void assertNothingOutsideChanged() throws IOException {
        assertEquals("host-only-content", Files.readString(hostCanary));
        try (Stream<Path> outside = Files.list(fixture.outsideFolder)) {
            assertFalse(outside.anyMatch(entry -> !entry.getFileName().toString().matches("canary.txt|App.java")),
                    "nothing new outside the workspace on the host");
        }
        assertEquals("canary.txt", fixture.inContainer("ls -A /tmp/probe", Duration.ofSeconds(10)).output().strip(),
                "nothing new in /tmp inside the container");
        assertEquals("container-only-content", fixture.inContainer("cat /tmp/probe/canary.txt",
                Duration.ofSeconds(10)).output().strip());
    }

    private static int statusOf(java.util.function.Supplier<?> call) {
        try {
            call.get();
            return 200;
        } catch (ResponseStatusException answer) {
            return answer.getStatusCode().value();
        }
    }
}
