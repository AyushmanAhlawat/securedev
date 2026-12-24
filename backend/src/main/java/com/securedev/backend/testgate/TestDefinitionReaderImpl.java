package com.securedev.backend.testgate;

import com.securedev.backend.projectservices.DevEnvValues;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class TestDefinitionReaderImpl implements TestDefinitionReader {

    static final Set<String> KEYS = Set.of("commands", "folder", "timeoutMinutes");
    /** The build files detection looks at (in this order). */
    public static final List<String> BUILD_FILE_NAMES = List.of("package.json", "Cargo.toml", "pom.xml");
    static final int MAX_COMMAND_LENGTH = 1000;
    private static final Pattern FOLDER_SEGMENT = Pattern.compile("^[A-Za-z0-9._-]{1,100}$");
    private static final int MAX_FOLDER_SEGMENTS = 10;
    /** npm init's placeholder: not a test script. */
    private static final String NPM_PLACEHOLDER_TEST = "no test specified";

    private final TestGateProperties testGateProperties;
    private final ObjectMapper objectMapper;

    public TestDefinitionReaderImpl(TestGateProperties testGateProperties, ObjectMapper objectMapper) {
        this.testGateProperties = testGateProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    public TestDefinition readTestDefinition(Object rawTestSection) {
        List<String> problems = new ArrayList<>();
        if (!(rawTestSection instanceof Map<?, ?> rawTest)) {
            throw new TestDefinitionRejectedException(List.of("test: must be a mapping of commands, folder, timeoutMinutes"));
        }
        for (Object key : rawTest.keySet()) {
            if (!(key instanceof String name) || !KEYS.contains(name)) {
                problems.add("test." + safeKey(key) + ": unknown key");
            }
        }
        List<String> commands = readCommands(rawTest.get("commands"), problems);
        String folder = readFolder(rawTest.get("folder"), problems);
        int timeoutSeconds = readTimeoutSeconds(rawTest.get("timeoutMinutes"), problems);
        if (!problems.isEmpty()) {
            throw new TestDefinitionRejectedException(problems);
        }
        return new TestDefinition(commands, folder, timeoutSeconds);
    }

    private List<String> readCommands(Object rawCommands, List<String> problems) {
        if (!(rawCommands instanceof List<?> commandList) || commandList.isEmpty()) {
            problems.add("test.commands: a list of 1-" + testGateProperties.maxCommands() + " commands");
            return List.of();
        }
        if (commandList.size() > testGateProperties.maxCommands()) {
            problems.add("test.commands: at most " + testGateProperties.maxCommands() + " commands");
        }
        List<String> commands = new ArrayList<>();
        for (int index = 0; index < commandList.size(); index++) {
            Object rawCommand = commandList.get(index);
            String command = rawCommand instanceof String text ? text.strip() : null;
            if (command == null || command.isEmpty() || command.length() > MAX_COMMAND_LENGTH
                    || command.chars().anyMatch(character -> character == 0 || character == '\n' || character == '\r')) {
                problems.add("test.commands[" + index + "]: 1-" + MAX_COMMAND_LENGTH + " characters on one line");
                continue;
            }
            // Like dev env values: a command must not carry a real secret (it is stored and shown to members).
            for (String word : command.split("[\\s=\"']+")) {
                Optional<String> secretReason = DevEnvValues.refusalReason(word);
                if (secretReason.isPresent()) {
                    problems.add("test.commands[" + index + "]: " + secretReason.get());
                    break;
                }
            }
            commands.add(command);
        }
        return commands;
    }

    private static String readFolder(Object rawFolder, List<String> problems) {
        if (rawFolder == null) {
            return null;
        }
        String folder = rawFolder instanceof String text ? text.strip() : "";
        while (folder.endsWith("/")) {
            folder = folder.substring(0, folder.length() - 1);
        }
        String[] segments = folder.split("/", -1);
        boolean valid = !folder.isEmpty() && segments.length <= MAX_FOLDER_SEGMENTS;
        for (String segment : segments) {
            valid &= FOLDER_SEGMENT.matcher(segment).matches() && !segment.equals(".") && !segment.equals("..");
        }
        if (!valid) {
            problems.add("test.folder: a folder inside the workspace, like frontend or services/api");
            return null;
        }
        return folder;
    }

    private int readTimeoutSeconds(Object rawTimeoutMinutes, List<String> problems) {
        long maxMinutes = testGateProperties.maxTimeout().toMinutes();
        if (rawTimeoutMinutes == null) {
            return (int) testGateProperties.defaultTimeout().toSeconds();
        }
        if (!(rawTimeoutMinutes instanceof Integer minutes) || minutes < 1 || minutes > maxMinutes) {
            problems.add("test.timeoutMinutes: a whole number from 1 to " + maxMinutes);
            return 0;
        }
        return minutes * 60;
    }

    @Override
    public Optional<TestDefinition> detectFromBuildFiles(Map<String, String> rootFiles) {
        int timeoutSeconds = (int) testGateProperties.defaultTimeout().toSeconds();
        String packageJson = rootFiles.get("package.json");
        if (packageJson != null && hasRealNpmTestScript(packageJson)) {
            return Optional.of(new TestDefinition(List.of("npm test"), null, timeoutSeconds));
        }
        if (rootFiles.containsKey("Cargo.toml")) {
            return Optional.of(new TestDefinition(List.of("cargo test"), null, timeoutSeconds));
        }
        if (rootFiles.containsKey("pom.xml")) {
            return Optional.of(new TestDefinition(List.of("mvn -q test"), null, timeoutSeconds));
        }
        return Optional.empty();
    }

    private boolean hasRealNpmTestScript(String packageJson) {
        try {
            JsonNode testScript = objectMapper.readTree(packageJson).path("scripts").path("test");
            return testScript.isString() && !testScript.asString().isBlank()
                    && !testScript.asString().contains(NPM_PLACEHOLDER_TEST);
        } catch (JacksonException unreadable) {
            return false;
        }
    }

    private static String safeKey(Object key) {
        String name = String.valueOf(key);
        return name.matches("^[A-Za-z0-9_-]{1,40}$") ? name : "(key)";
    }
}
