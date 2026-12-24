package com.securedev.backend.testgate;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestDefinitionReaderImplTest {

    private final TestDefinitionReaderImpl reader = new TestDefinitionReaderImpl(
            new TestGateProperties(3, Duration.ofMinutes(10), Duration.ofMinutes(60), 262_144, Duration.ofSeconds(10), 60, 20),
            JsonMapper.builder().build());

    @Test
    void aValidSectionWithDefaults() {
        assertEquals(new TestDefinition(List.of("npm ci", "npm test"), "frontend", 900),
                reader.readTestDefinition(Map.of("commands", List.of("npm ci", " npm test "), "folder", "frontend/",
                        "timeoutMinutes", 15)));
        assertEquals(new TestDefinition(List.of("cargo test"), null, 600),
                reader.readTestDefinition(Map.of("commands", List.of("cargo test"))));
    }

    @Test
    void everyProblemIsNamedWithoutValues() {
        List<String> problems = assertThrows(TestDefinitionRejectedException.class, () -> reader.readTestDefinition(
                Map.of("commands", List.of("a", "b\nc", "d", "e"), "folder", "../etc", "timeoutMinutes", 61,
                        "image", "x"))).getProblems();
        assertTrue(problems.contains("test.image: unknown key"), problems.toString());
        assertTrue(problems.contains("test.commands: at most 3 commands"), problems.toString());
        assertTrue(problems.contains("test.commands[1]: 1-1000 characters on one line"), problems.toString());
        assertTrue(problems.contains("test.folder: a folder inside the workspace, like frontend or services/api"));
        assertTrue(problems.contains("test.timeoutMinutes: a whole number from 1 to 60"));
        for (Object bad : List.of("npm test", Map.of(), Map.of("commands", List.of()), Map.of("commands", List.of(" ")),
                Map.of("commands", List.of("npm test"), "folder", "/abs"), Map.of("commands", List.of("npm test"), "folder", "a/./b"),
                Map.of("commands", List.of("npm test"), "timeoutMinutes", "10"))) {
            assertThrows(TestDefinitionRejectedException.class, () -> reader.readTestDefinition(bad), String.valueOf(bad));
        }
        List<String> secret = assertThrows(TestDefinitionRejectedException.class, () -> reader.readTestDefinition(
                Map.of("commands", List.of("GITHUB_TOKEN=ghp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8 npm test")))).getProblems();
        assertEquals(1, secret.size());
        assertTrue(secret.getFirst().startsWith("test.commands[0]: "), secret.toString());
        assertTrue(secret.stream().noneMatch(problem -> problem.contains("ghp_")), "never the value");
    }

    @Test
    void detectionFromTheBuildFiles() {
        assertEquals(Optional.of(List.of("npm test")), commandsOf(Map.of("package.json", "{\"scripts\":{\"test\":\"vitest run\"}}")));
        assertEquals(Optional.empty(), commandsOf(Map.of("package.json",
                "{\"scripts\":{\"test\":\"echo \\\"Error: no test specified\\\" && exit 1\"}}")), "npm init's placeholder");
        assertEquals(Optional.empty(), commandsOf(Map.of("package.json", "not json")));
        assertEquals(Optional.of(List.of("cargo test")), commandsOf(Map.of("package.json", "{}", "Cargo.toml", "")));
        assertEquals(Optional.of(List.of("mvn -q test")), commandsOf(Map.of("pom.xml", "<project/>")));
        assertEquals(Optional.empty(), commandsOf(Map.of()));
    }

    private Optional<List<String>> commandsOf(Map<String, String> rootFiles) {
        return reader.detectFromBuildFiles(rootFiles).map(TestDefinition::commands);
    }
}
