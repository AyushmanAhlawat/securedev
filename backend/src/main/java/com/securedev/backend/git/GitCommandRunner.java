package com.securedev.backend.git;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Runs git commands for the git package. The only place that hands a token to git:
 * through one-command env settings, never in the URL, the arguments or any .git/config.
 */
final class GitCommandRunner {

    static final String GITHUB_HTTPS_URL_PREFIX = "https://github.com/";

    /** Max stdout kept (e.g. a big diff); the rest is read and dropped. */
    static final int MAX_GIT_OUTPUT_BYTES = 1024 * 1024;
    private static final int MAX_GIT_ERROR_OUTPUT_BYTES = 64 * 1024;
    /** Keep only the end of git's output for error messages (git never prints the env token). */
    private static final int MAX_GIT_OUTPUT_CHARS_IN_ERRORS = 2000;

    /** stdout of a finished git command; truncated = it was longer than MAX_GIT_OUTPUT_BYTES. */
    record GitCommandOutput(String standardOutput, boolean truncated, int exitCode) {

        GitCommandOutput(String standardOutput, boolean truncated) {
            this(standardOutput, truncated, 0);
        }
    }

    /**
     * Inherited env vars that could hand git other credentials, config or repository locations; always removed.
     * GIT_DIR / GIT_WORK_TREE are then set only from a {@link WorkspaceGitLocation}.
     */
    private static final List<String> INHERITED_GIT_VARIABLES_TO_REMOVE = List.of(
            "GIT_ASKPASS", "SSH_ASKPASS", "GIT_CONFIG", "GIT_CONFIG_PARAMETERS", "GIT_CONFIG_COUNT",
            "GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_COMMON_DIR", "GIT_OBJECT_DIRECTORY",
            "GIT_ALTERNATE_OBJECT_DIRECTORIES", "GIT_NAMESPACE");

    /** git output that means GitHub refused the token (no helper or prompt can step in any more). */
    private static final Pattern AUTHENTICATION_FAILURE_PATTERN = Pattern.compile(
            "could not read (username|password)|authentication failed|returned error: 40[13]"
                    + "|invalid username or (password|token)|permission to \\S+ denied",
            Pattern.CASE_INSENSITIVE);

    /** Secret-like text redacted from git output before it goes into an exception message (and so a log). */
    private static final Pattern AUTHORIZATION_LINE_PATTERN = Pattern.compile("(?im)^.*authorization:.*$");
    private static final Pattern URL_CREDENTIALS_PATTERN = Pattern.compile("(?i)\\b([a-z][a-z0-9+.-]*://)[^/\\s@]+@");
    private static final Pattern GITHUB_TOKEN_PATTERN = Pattern.compile(
            "\\b(?:gh[pousr]_[A-Za-z0-9]+|github_pat_[A-Za-z0-9_]+)");
    private static final Pattern ACCESS_TOKEN_USER_PATTERN = Pattern.compile("(?i)x-access-token\\S*");
    private static final String REDACTED = "[REDACTED]";
    /** Absolute server paths ("/Users/.../workspaces/ws-1"), but not "refs/heads/x" or "https://host/x". */
    private static final Pattern ABSOLUTE_SERVER_PATH_PATTERN = Pattern.compile("(?<![\\w.~:/-])/[^\\s'\":]+");
    private static final String SERVER_PATH_PLACEHOLDER = "[PATH]";

    /** Test-only: sees every git process just before it starts (null in production). */
    static volatile Consumer<ProcessBuilder> gitProcessObserverForTests;

    private GitCommandRunner() {
    }

    /** Builds (does not start) a git process; the token, if any, goes only into its environment. */
    static ProcessBuilder buildGitProcess(List<String> gitCommand, String repositoryAccessToken) {
        return buildGitProcess(gitCommand, repositoryAccessToken, Map.of(), null);
    }

    /**
     * Every git process gets the same locked-down environment: only the App token SecureDev passes,
     * no system/global config, no credential helper, no askpass, no prompt, and an empty HOME.
     * Applied after the caller's extra env, so it can never be overridden.
     *
     * @param workspaceGitLocation null for commands outside a workspace (mirror clone/fetch, ls-remote);
     *                             otherwise git uses exactly this git store and work tree
     */
    static ProcessBuilder buildGitProcess(List<String> gitCommand, String repositoryAccessToken,
                                          Map<String, String> extraGitEnvironment,
                                          WorkspaceGitLocation workspaceGitLocation) {
        ProcessBuilder gitProcessBuilder = new ProcessBuilder(gitCommand);
        Map<String, String> gitEnvironment = gitProcessBuilder.environment();
        gitEnvironment.putAll(extraGitEnvironment);
        INHERITED_GIT_VARIABLES_TO_REMOVE.forEach(gitEnvironment::remove);
        gitEnvironment.keySet().removeIf(variableName ->
                variableName.startsWith("GIT_CONFIG_KEY_") || variableName.startsWith("GIT_CONFIG_VALUE_"));

        gitEnvironment.put("GIT_CONFIG_NOSYSTEM", "1");
        gitEnvironment.put("GIT_CONFIG_GLOBAL", "/dev/null");
        // Never ask for a password in a terminal.
        gitEnvironment.put("GIT_TERMINAL_PROMPT", "0");
        gitEnvironment.put("HOME", GitIsolatedHome.getGitHomeDirectoryPath().toString());
        // User paths are plain file names: "*" or ":(glob)" never act as wildcards/magic.
        gitEnvironment.put("GIT_LITERAL_PATHSPECS", "1");
        if (workspaceGitLocation != null) {
            gitEnvironment.put("GIT_DIR", workspaceGitLocation.gitStorePath().toString());
            gitEnvironment.put("GIT_WORK_TREE", workspaceGitLocation.workTreePath().toString());
        }

        Map<String, String> gitConfigEntries = new LinkedHashMap<>();
        // Empty values clear every helper/askpass set anywhere (incl. a repo's own .git/config).
        gitConfigEntries.put("credential.helper", "");
        gitConfigEntries.put("core.askPass", "");
        if (repositoryAccessToken != null) {
            gitConfigEntries.put(repositoryAccessTokenConfigKey(), repositoryAccessTokenConfigValue(repositoryAccessToken));
        }
        applyGitConfigEntries(gitEnvironment, gitConfigEntries);
        return gitProcessBuilder;
    }

    /**
     * One-time git settings through env vars (git 2.31+), for THIS command only: e.g. the auth header.
     * Env settings are not written to .git/config, and other users can't see them in `ps`.
     */
    private static void applyGitConfigEntries(Map<String, String> gitEnvironment, Map<String, String> gitConfigEntries) {
        int entryIndex = 0;
        for (Map.Entry<String, String> gitConfigEntry : gitConfigEntries.entrySet()) {
            gitEnvironment.put("GIT_CONFIG_KEY_" + entryIndex, gitConfigEntry.getKey());
            gitEnvironment.put("GIT_CONFIG_VALUE_" + entryIndex, gitConfigEntry.getValue());
            entryIndex++;
        }
        gitEnvironment.put("GIT_CONFIG_COUNT", String.valueOf(entryIndex));
    }

    private static String repositoryAccessTokenConfigKey() {
        return "http." + GITHUB_HTTPS_URL_PREFIX + ".extraheader";
    }

    private static String repositoryAccessTokenConfigValue(String repositoryAccessToken) {
        String basicCredentials = Base64.getEncoder().encodeToString(
                ("x-access-token:" + repositoryAccessToken).getBytes(StandardCharsets.UTF_8));
        return "AUTHORIZATION: basic " + basicCredentials;
    }

    /**
     * Runs git and waits for it.
     *
     * @param repositoryAccessToken null for local-only commands
     * @param safeGitTaskDescription used in error messages, e.g. "git fetch for acme/app"; must not contain secrets
     * @throws GitAuthenticationFailedException if GitHub refused the token
     * @throws IllegalStateException if git fails, times out or cannot start
     */
    static void runGitCommand(List<String> gitCommand, String repositoryAccessToken,
                              Duration gitTimeout, String safeGitTaskDescription) {
        runGitCommandForOutput(gitCommand, repositoryAccessToken, Map.of(), gitTimeout, safeGitTaskDescription);
    }

    /**
     * Like {@link #runGitCommand} but returns stdout (stderr only feeds error messages).
     *
     * @param extraGitEnvironment e.g. GIT_COMMITTER_NAME; never a token (use repositoryAccessToken)
     */
    static GitCommandOutput runGitCommandForOutput(List<String> gitCommand, String repositoryAccessToken,
                                                   Map<String, String> extraGitEnvironment,
                                                   Duration gitTimeout, String safeGitTaskDescription) {
        return runGitCommandForOutput(gitCommand, repositoryAccessToken, extraGitEnvironment, null,
                gitTimeout, safeGitTaskDescription);
    }

    /** Like the method above, inside one workspace (GIT_DIR + GIT_WORK_TREE from the location). */
    static GitCommandOutput runGitCommandForOutput(List<String> gitCommand, String repositoryAccessToken,
                                                   Map<String, String> extraGitEnvironment,
                                                   WorkspaceGitLocation workspaceGitLocation,
                                                   Duration gitTimeout, String safeGitTaskDescription) {
        return runGitCommandForOutput(gitCommand, repositoryAccessToken, extraGitEnvironment, workspaceGitLocation,
                gitTimeout, safeGitTaskDescription, Set.of(0));
    }

    /**
     * Same, for commands whose non-zero exit is an answer (e.g. merge-tree exits 1 on conflicts): those exit codes
     * return normally with {@link GitCommandOutput#exitCode()}; any other non-zero exit still throws.
     */
    static GitCommandOutput runGitCommandForOutput(List<String> gitCommand, String repositoryAccessToken,
                                                   Map<String, String> extraGitEnvironment,
                                                   WorkspaceGitLocation workspaceGitLocation,
                                                   Duration gitTimeout, String safeGitTaskDescription,
                                                   Set<Integer> acceptedExitCodes) {
        try {
            ProcessBuilder gitProcessBuilder = buildGitProcess(gitCommand, repositoryAccessToken, extraGitEnvironment,
                    workspaceGitLocation);
            Consumer<ProcessBuilder> gitProcessObserver = gitProcessObserverForTests;
            if (gitProcessObserver != null) {
                gitProcessObserver.accept(gitProcessBuilder);
            }
            Process gitProcess = gitProcessBuilder.start();
            gitProcess.getOutputStream().close(); // git never waits for input
            // Drain both streams on their own (virtual) threads so a chatty git never blocks and the timeout works.
            BoundedOutputBuffer standardOutput = new BoundedOutputBuffer(MAX_GIT_OUTPUT_BYTES);
            BoundedOutputBuffer errorOutput = new BoundedOutputBuffer(MAX_GIT_ERROR_OUTPUT_BYTES);
            Thread standardOutputReader = Thread.ofVirtual().start(() -> standardOutput.drain(gitProcess.getInputStream()));
            Thread errorOutputReader = Thread.ofVirtual().start(() -> errorOutput.drain(gitProcess.getErrorStream()));

            boolean finished = gitProcess.waitFor(gitTimeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                gitProcess.destroyForcibly();
                throw new IllegalStateException(safeGitTaskDescription + " timed out");
            }
            standardOutputReader.join(TimeUnit.SECONDS.toMillis(5));
            errorOutputReader.join(TimeUnit.SECONDS.toMillis(5));
            if (!acceptedExitCodes.contains(gitProcess.exitValue())) {
                String gitFailureOutput = errorOutput.toUtf8String() + "\n" + standardOutput.toUtf8String();
                if (AUTHENTICATION_FAILURE_PATTERN.matcher(gitFailureOutput).find()) {
                    throw new GitAuthenticationFailedException(); // fixed message only, no git output
                }
                // Redact before cutting, so a token split by the cut can't slip through.
                throw new IllegalStateException(safeGitTaskDescription + " failed: "
                        + lastChars(redactServerPaths(redactSecrets(gitFailureOutput))));
            }
            return new GitCommandOutput(standardOutput.toUtf8String(), standardOutput.isTruncated(),
                    gitProcess.exitValue());
        } catch (IOException ioException) {
            throw new IllegalStateException("Could not run git (is git installed?)", ioException);
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(safeGitTaskDescription + " was interrupted", interruptedException);
        }
    }

    /** Removes Authorization lines, user:pass@ in URLs, GitHub tokens and x-access-token from git output. */
    static String redactSecrets(String gitOutput) {
        String redactedOutput = AUTHORIZATION_LINE_PATTERN.matcher(gitOutput).replaceAll(REDACTED);
        redactedOutput = URL_CREDENTIALS_PATTERN.matcher(redactedOutput).replaceAll("$1" + REDACTED + "@");
        redactedOutput = GITHUB_TOKEN_PATTERN.matcher(redactedOutput).replaceAll(REDACTED);
        return ACCESS_TOKEN_USER_PATTERN.matcher(redactedOutput).replaceAll(REDACTED);
    }

    /** Replaces absolute server paths in git output (e.g. "Cloning into '/srv/.../ws-1'") with [PATH]. */
    static String redactServerPaths(String gitOutput) {
        return ABSOLUTE_SERVER_PATH_PATTERN.matcher(gitOutput).replaceAll(SERVER_PATH_PLACEHOLDER);
    }

    private static String lastChars(String gitOutput) {
        String strippedGitOutput = gitOutput.strip();
        return strippedGitOutput.length() <= MAX_GIT_OUTPUT_CHARS_IN_ERRORS
                ? strippedGitOutput
                : strippedGitOutput.substring(strippedGitOutput.length() - MAX_GIT_OUTPUT_CHARS_IN_ERRORS);
    }

    /** Keeps the first maxBytes of a stream and keeps reading (dropping) the rest so git never blocks. */
    private static final class BoundedOutputBuffer {

        private final ByteArrayOutputStream keptBytes = new ByteArrayOutputStream();
        private final int maxBytes;
        private volatile boolean truncated;

        BoundedOutputBuffer(int maxBytes) {
            this.maxBytes = maxBytes;
        }

        void drain(InputStream gitOutputStream) {
            byte[] readBuffer = new byte[8192];
            try (gitOutputStream) {
                int readCount;
                while ((readCount = gitOutputStream.read(readBuffer)) != -1) {
                    int keepCount = Math.min(readCount, maxBytes - keptBytes.size());
                    if (keepCount > 0) {
                        keptBytes.write(readBuffer, 0, keepCount);
                    }
                    if (keepCount < readCount) {
                        truncated = true;
                    }
                }
            } catch (IOException ignored) {
                // process ended or was killed; keep what we have
            }
        }

        String toUtf8String() {
            return keptBytes.toString(StandardCharsets.UTF_8);
        }

        boolean isTruncated() {
            return truncated;
        }
    }
}
