package com.securedev.backend.file;

import com.securedev.backend.git.GitCommitAuthor;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C2 regression test for G3: host-side work on the work tree (git) runs while the workspace container is paused, so the
 * terminal cannot swap a checked folder for a link meanwhile. Also measures how long a pause around git lasts.
 */
@EnabledIf("com.securedev.backend.file.FileHelperContainerFixture#nativeImageUnderTest")
class WorkTreePauseRaceProbeTest {

    private static final Duration SWAP_TIME = Duration.ofSeconds(4);

    private FileHelperContainerFixture fixture;

    @BeforeEach
    void container() throws IOException {
        fixture = new FileHelperContainerFixture(null);
    }

    @AfterEach
    void removeContainer() throws IOException {
        fixture.close();
    }

    @Test
    void hostWritesUnderThePauseNeverFollowASwappedFolder() throws Exception {
        Files.createDirectories(fixture.workTree.resolve("d"));
        Map<String, Integer> withoutPause = writeWhileTerminalSwaps(false);
        long escapedWithoutPause = outsideEntries();
        clearOutside();
        Map<String, Integer> withPause = writeWhileTerminalSwaps(true);

        System.out.println("C2 pause probe: without pause " + withoutPause + ", " + escapedWithoutPause
                + " files landed outside; with pause " + withPause + ", " + outsideEntries() + " outside");
        assertEquals(0, outsideEntries(), "under the pause nothing is ever written through the link");
        assertTrue(withPause.getOrDefault("written", 0) > 0, "writes did happen under the pause");
    }

    /** (e) how long the container is paused around git status and a commit (real git on the host). */
    @Test
    void measurePauseAroundGitStatusAndCommit() throws Exception {
        LocalGitTestRepository remote = new LocalGitTestRepository(fixture.testRoot.resolve("remote"), "acme/demo",
                fixture.testRoot.resolve("author"));
        for (int file = 0; file < 200; file++) {
            remote.pushFile("src/file-" + file + ".txt", "line " + file + "\n");
        }
        WorkspaceGitService gitService = LocalGitTestRepository.workspaceGitServiceForRemote(
                fixture.testRoot.resolve("remote").toUri().toString());
        WorkspaceGitLocation location = new WorkspaceGitLocation(fixture.testRoot.resolve("store"), fixture.workTree);
        gitService.cloneWorkspaceFromMirror(remote.bareRepositoryPath(), "main", "acme/demo", location, null);
        GitCommitAuthor author = GitCommitAuthor.ofGithubUser("measure", 1L);

        List<String> lines = new ArrayList<>();
        lines.add(measure("git status (200 files) alone", () -> gitService.listChangedFiles(location)));
        lines.add(measure("git status (200 files) under the pause", () -> fixture.workTreeGuard.whileContainerPaused(
                fixture.workspaceId, List.of(), () -> gitService.listChangedFiles(location))));
        int[] next = {0};
        lines.add(measure("commit of 1 file under the pause", () -> {
            Path changed = fixture.workTree.resolve("src/file-" + next[0]++ + ".txt");
            writeQuietly(changed, "changed\n");
            String relative = fixture.workTree.relativize(changed).toString();
            return fixture.workTreeGuard.whileContainerPaused(fixture.workspaceId, List.of(relative),
                    () -> gitService.commit(location, "measure", List.of(relative), author));
        }));
        lines.forEach(line -> System.out.println("C2 measure: " + line));
    }

    private Map<String, Integer> writeWhileTerminalSwaps(boolean paused) throws Exception {
        String loop = "end=$((SECONDS+" + SWAP_TIME.toSeconds() + ")); while [ $SECONDS -lt $end ]; do\n"
                + "mv -T d d.real; ln -sfn '" + fixture.outsideFolder + "' d; rm d; mv -T d.real d\n"
                + "done 2>/dev/null; echo swapped";
        CompletableFuture<String> terminal = CompletableFuture.supplyAsync(() ->
                fixture.inContainer(loop, SWAP_TIME.plusSeconds(20)).output());
        Thread.sleep(200);
        Map<String, Integer> outcomes = new TreeMap<>();
        int round = 0;
        while (!terminal.isDone()) {
            String relative = "d/host-" + paused + "-" + round++ + ".txt";
            Supplier<String> hostWrite = () -> {
                // What git does on the host: check, then write by path.
                writeQuietly(fixture.workTree.resolve(relative), "x");
                return "written";
            };
            String outcome;
            try {
                outcome = paused
                        ? fixture.workTreeGuard.whileContainerPaused(fixture.workspaceId, List.of(relative), hostWrite)
                        : hostWrite.get();
            } catch (ResponseStatusException refused) {
                outcome = String.valueOf(refused.getStatusCode().value());
            } catch (UncheckedIOException folderMissingMeanwhile) {
                outcome = "missing";
            }
            outcomes.merge(outcome, 1, Integer::sum);
        }
        assertTrue(terminal.get().contains("swapped"));
        return outcomes;
    }

    private long outsideEntries() throws IOException {
        try (Stream<Path> entries = Files.list(fixture.outsideFolder)) {
            return entries.count();
        }
    }

    private void clearOutside() throws IOException {
        try (Stream<Path> entries = Files.list(fixture.outsideFolder)) {
            for (Path entry : entries.toList()) {
                Files.delete(entry);
            }
        }
    }

    private static void writeQuietly(Path path, String content) {
        try {
            Files.writeString(path, content);
        } catch (IOException writeFailure) {
            throw new UncheckedIOException(writeFailure);
        }
    }

    private static String measure(String operation, Supplier<?> call) {
        int runs = 10;
        call.get();
        List<Long> millis = new ArrayList<>();
        for (int run = 0; run < runs; run++) {
            long started = System.nanoTime();
            call.get();
            millis.add((System.nanoTime() - started) / 1_000_000);
        }
        Collections.sort(millis);
        return String.format("%s: median %d ms, max %d ms (%d runs)", operation, millis.get(runs / 2),
                millis.getLast(), runs);
    }
}
