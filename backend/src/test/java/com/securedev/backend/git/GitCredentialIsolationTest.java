package com.securedev.backend.git;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Git must use only the token SecureDev gives it: a credential helper from the machine's
 * config must never run, and a refused token must end in a safe, typed error.
 * The "GitHub" here is a server on 127.0.0.1 inside the test that answers every request with 401.
 */
class GitCredentialIsolationTest {

    private static final String FAKE_REPOSITORY_ACCESS_TOKEN = "ghs_fakeTokenForUnitTestOnly";

    @TempDir
    Path temporaryDirectory;

    private HttpServer rejectingGitServer;
    private String rejectingRepositoryUrl;
    private Path fakeHomeDirectoryPath;
    private Path fakeGlobalGitConfigPath;
    private Path helperMarkerPath;

    @BeforeEach
    void startRejectingServerAndWriteFakeGlobalConfig() throws IOException {
        rejectingGitServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        rejectingGitServer.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"test\"");
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        rejectingGitServer.start();
        rejectingRepositoryUrl = "http://127.0.0.1:" + rejectingGitServer.getAddress().getPort() + "/acme/demo-repo.git";

        // A "machine" global config whose credential helper leaves a marker file when git calls it.
        fakeHomeDirectoryPath = Files.createDirectories(temporaryDirectory.resolve("fake-home"));
        helperMarkerPath = temporaryDirectory.resolve("credential-helper-was-called");
        Path helperScriptPath = temporaryDirectory.resolve("marker-helper.sh");
        Files.writeString(helperScriptPath, "#!/bin/sh\ntouch '" + helperMarkerPath + "'\n"
                + "echo username=machine-user\necho password=machine-password\n");
        assertTrue(helperScriptPath.toFile().setExecutable(true));
        fakeGlobalGitConfigPath = fakeHomeDirectoryPath.resolve(".gitconfig");
        Files.writeString(fakeGlobalGitConfigPath, "[credential]\n\thelper = !'" + helperScriptPath + "'\n");
    }

    @AfterEach
    void stopServer() {
        rejectingGitServer.stop(0);
    }

    /** Control: plain git with that config DOES call the helper, so the next test can detect a call. */
    @Test
    void plainGitWithMachineConfigCallsTheHelper() throws IOException, InterruptedException {
        ProcessBuilder plainGitProcessBuilder = new ProcessBuilder("git", "ls-remote", "--", rejectingRepositoryUrl)
                .redirectErrorStream(true);
        Map<String, String> plainGitEnvironment = plainGitProcessBuilder.environment();
        plainGitEnvironment.put("HOME", fakeHomeDirectoryPath.toString());
        plainGitEnvironment.put("GIT_CONFIG_GLOBAL", fakeGlobalGitConfigPath.toString());
        plainGitEnvironment.put("GIT_CONFIG_NOSYSTEM", "1"); // keep the real keychain helper out of the control
        plainGitEnvironment.put("GIT_TERMINAL_PROMPT", "0");
        Process plainGitProcess = plainGitProcessBuilder.start();
        plainGitProcess.getOutputStream().close();
        plainGitProcess.getInputStream().readAllBytes();
        assertTrue(plainGitProcess.waitFor(60, TimeUnit.SECONDS));

        assertTrue(Files.exists(helperMarkerPath), "control: the machine helper should have been called");
    }

    @Test
    void gitCommandRunnerNeverCallsMachineHelperAndReportsSafeAuthError() {
        // Even a caller env pointing at the machine config can't switch the helper back on.
        GitAuthenticationFailedException tokenRejected = assertThrows(GitAuthenticationFailedException.class,
                () -> GitCommandRunner.runGitCommandForOutput(
                        List.of("git", "ls-remote", "--", rejectingRepositoryUrl), FAKE_REPOSITORY_ACCESS_TOKEN,
                        Map.of("HOME", fakeHomeDirectoryPath.toString(),
                                "GIT_CONFIG_GLOBAL", fakeGlobalGitConfigPath.toString(),
                                "GIT_ASKPASS", temporaryDirectory.resolve("marker-helper.sh").toString()),
                        Duration.ofSeconds(60), "git ls-remote for acme/demo-repo"));

        assertFalse(Files.exists(helperMarkerPath), "a machine credential helper or askpass was called");
        assertEquals("GitHub rejected the SecureDev App token", tokenRejected.getMessage());
        assertFalse(tokenRejected.getMessage().contains(FAKE_REPOSITORY_ACCESS_TOKEN));
        assertFalse(tokenRejected.getMessage().contains("127.0.0.1"), "no URL or git output in the message");
    }

    @Test
    void otherGitFailuresHaveSecretsRedacted() {
        String gitOutput = String.join("\n",
                "fatal: unable to access 'https://octocat:hunter2@github.com/acme/demo-repo.git/': boom",
                "Authorization: basic eC1hY2Nlc3MtdG9rZW46Z2hzX3NlY3JldA==",
                "  > AUTHORIZATION: Bearer abc123",
                "token ghs_AbCdEf123456 and ghp_ZyX987 and github_pat_11ABC_def456 seen",
                "user x-access-token:ghs_inline@github.com",
                "error: pathspec 'src/App.java' did not match");

        String redactedOutput = GitCommandRunner.redactSecrets(gitOutput);

        for (String secretText : List.of("hunter2", "octocat:", "eC1hY2Nlc3M", "abc123", "ghs_", "ghp_",
                "github_pat_", "x-access-token", "AbCdEf123456")) {
            assertFalse(redactedOutput.contains(secretText), "not redacted: " + secretText);
        }
        assertTrue(redactedOutput.contains("https://[REDACTED]@github.com/acme/demo-repo.git/"));
        assertTrue(redactedOutput.contains("error: pathspec 'src/App.java' did not match"),
                "harmless git output should stay readable");
    }

    /** Feature H: no server paths in exception messages (and so in logs). */
    @Test
    void absoluteServerPathsAreRedactedButRefsAndUrlsStay() {
        String gitOutput = String.join("\n",
                "Cloning into '/Users/someone/securedev/backend/workspaces/ws-1a2b3c4d'...",
                "fatal: Invalid path '/srv/securedev/git-workspace-stores': No such file or directory",
                "error: failed to push some refs to 'https://github.com/acme/demo-repo.git'",
                " ! refs/heads/securedev/octocat/x:refs/heads/securedev/octocat/x [rejected]");

        String redactedOutput = GitCommandRunner.redactServerPaths(gitOutput);

        assertFalse(redactedOutput.contains("/Users/"), redactedOutput);
        assertFalse(redactedOutput.contains("/srv/"), redactedOutput);
        assertTrue(redactedOutput.contains("Cloning into '[PATH]'"), redactedOutput);
        assertTrue(redactedOutput.contains("'https://github.com/acme/demo-repo.git'"), redactedOutput);
        assertTrue(redactedOutput.contains("refs/heads/securedev/octocat/x [rejected]"), redactedOutput);
    }
}
