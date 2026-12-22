package com.securedev.backend.projectservices;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Feature I3 (S.2, S.5): only the allowed keys, approved images and dev-looking env values get through. */
class ProjectServicesFileReaderImplTest {

    static final ProjectServicesProperties PROPERTIES = new ProjectServicesProperties(Map.of(
            "mongo:7", approved("a", 27017),
            "redis:7", approved("b", 6379),
            "postgres:16", approved("c", 5432)),
            4, 50, 20, 10, Duration.ofMinutes(15), 262_144, "service-data", 1.0, 1L << 30, 256, false, false);

    static ProjectServicesProperties.ApprovedServiceImage approved(String digestCharacter, int port) {
        return new ProjectServicesProperties.ApprovedServiceImage("sha256:" + digestCharacter.repeat(64), port,
                "999:999", "/data", List.of("/tmp"), List.of("server", "--bind", "127.0.0.1"), null);
    }

    private final ProjectServicesFileReader reader = new ProjectServicesFileReaderImpl(PROPERTIES);

    @Test
    void aFullValidFileIsRead() {
        ProjectServicesDefinition definition = reader.readServicesFile("""
                services:
                  - name: mongo:7
                    env:
                      MONGO_INITDB_DATABASE: app
                    init: scripts/seed.js
                  - name: redis:7
                    alias: cache
                env:
                  MONGO_URI: mongodb://localhost:27017/app
                  REDIS_URL: redis://localhost:6379
                  DB_PASSWORD: dev
                  DEBUG: true
                  PORT: 3000
                setup:
                  - cd frontend && npm install
                run:
                  web:
                    command: npm run dev
                    port: 5173
                """);

        assertEquals(2, definition.services().size());
        assertEquals("mongo", definition.services().getFirst().alias(), "default alias = image name");
        assertEquals("scripts/seed.js", definition.services().getFirst().init());
        assertEquals("cache", definition.services().get(1).alias());
        assertEquals("mongodb://localhost:27017/app", definition.env().get("MONGO_URI"));
        assertEquals("true", definition.env().get("DEBUG"));
        assertEquals("3000", definition.env().get("PORT"));
        assertEquals(List.of("cd frontend && npm install"), definition.setup());
        assertEquals(5173, definition.run().get("web").port());
        assertFalse(definition.toString().contains("localhost"), "toString holds counts only");
    }

    @ParameterizedTest
    @ValueSource(strings = {"privileged: true", "volumes: [\"/:/host\"]", "ports: [\"27017:27017\"]",
            "build: .", "network_mode: host", "devices: [\"/dev/sda\"]", "cap_add: [SYS_ADMIN]",
            "extra_hosts: [\"x:1.2.3.4\"]", "security_opt: [\"seccomp:unconfined\"]", "pid: host", "user: root",
            "command: sh", "entrypoint: sh", "image: evil:latest", "docker_socket: true"})
    void everyForbiddenServiceKeyIsRefused(String forbiddenSetting) {
        ProjectServicesFileRejectedException refused = assertThrows(ProjectServicesFileRejectedException.class,
                () -> reader.readServicesFile("services:\n  - name: mongo:7\n    " + forbiddenSetting + "\n"));
        String forbiddenKey = forbiddenSetting.substring(0, forbiddenSetting.indexOf(':'));
        assertTrue(refused.getProblems().contains("services[0]." + forbiddenKey + ": not allowed in SecureDev"),
                refused.getProblems().toString());
    }

    @Test
    void unknownKeysAnywhereAreRefused() {
        ProjectServicesFileRejectedException refused = assertThrows(ProjectServicesFileRejectedException.class,
                () -> reader.readServicesFile("""
                        version: 3
                        services:
                          - name: redis:7
                            replicas: 3
                        run:
                          web: {command: npm start, port: 3000, host: 0.0.0.0}
                        """));
        assertEquals(List.of("version: unknown key", "services[0].replicas: unknown key", "run.web.host: unknown key"),
                refused.getProblems());
    }

    @Test
    void onlyApprovedImagesAreAccepted() {
        for (String image : List.of("mongo:latest", "mongo:6", "evil/mongo:7", "mongo:7@sha256:abc", "nginx:1")) {
            ProjectServicesFileRejectedException refused = assertThrows(ProjectServicesFileRejectedException.class,
                    () -> reader.readServicesFile("services:\n  - name: \"" + image + "\"\n"));
            assertTrue(refused.getProblems().getFirst().startsWith("services[0].name: image not on the approved list"),
                    image);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "AKIAIOSFODNN7EXAMPLE",
            "ghp_0123456789abcdefghijABCDEFGHIJ012345",
            "github_pat_11AAAAAAA0123456789_abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOP",
            "sk_live_51HxYzAbCdEfGhIjKlMnOp",
            "xoxb-123456789012-123456789012-abcdefghij",
            "AIzaSyD-1234567890abcdefghijklmnopqrstu",
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U",
            "mongodb+srv://admin:Pr0dPassw0rd@cluster0.abcd.mongodb.net/app",
            "postgres://app:secret@db.prod.example.com:5432/app",
            "q8Zr2Lp9Vx4Tn7Kw1Hs6Bd3Fg5Jm0YcRuEoAiQe",
            "4f3c2b1a9e8d7c6b5a4f3e2d1c0b9a8f7e6d5c4b"})
    void secretLookingEnvValuesAreRefusedWithAHint(String secretLookingValue) {
        ProjectServicesFileRejectedException refused = assertThrows(ProjectServicesFileRejectedException.class,
                () -> reader.readServicesDefinition(Map.of("env", Map.of("SOME_KEY", secretLookingValue))));
        String problem = refused.getProblems().getFirst();
        assertTrue(problem.startsWith("env.SOME_KEY: "), problem);
        assertTrue(problem.contains("dev"), "a hint to use dev values: " + problem);
        assertFalse(problem.contains(secretLookingValue), "the value itself is never repeated");
    }

    @Test
    void privateKeysAndCloudCredentialsAreRefusedAndDevValuesPass() {
        assertThrows(ProjectServicesFileRejectedException.class, () -> reader.readServicesDefinition(
                Map.of("env", Map.of("KEY", "-----BEGIN RSA PRIVATE KEY----- abc"))));
        assertThrows(ProjectServicesFileRejectedException.class, () -> reader.readServicesDefinition(
                Map.of("services", List.of(Map.of("name", "postgres:16",
                        "env", Map.of("POSTGRES_PASSWORD", "AKIAIOSFODNN7EXAMPLE"))))), "service env too");
        for (String devValue : List.of("dev", "password", "postgres://app:dev@localhost:5432/app",
                "mongodb://localhost:27017/app", "redis://127.0.0.1:6379/0", "http://localhost:5173",
                "/workspace/frontend/node_modules/.bin", "development", "my-dev-secret-for-local-sessions",
                "1.2.3", "true", "3000")) {
            assertEquals(devValue, reader.readServicesDefinition(Map.of("env", Map.of("X", devValue))).env().get("X"));
        }
    }

    @Test
    void reservedNamesDockerSocketAndBadPathsAreRefused() {
        ProjectServicesFileRejectedException refused = assertThrows(ProjectServicesFileRejectedException.class,
                () -> reader.readServicesFile("""
                        services:
                          - name: mongo:7
                            init: ../../etc/passwd
                          - name: redis:7
                            alias: packages
                        env:
                          PATH: /tmp
                          NPM_CONFIG_REGISTRY: http://evil
                          LD_PRELOAD: /tmp/x.so
                          SOCK: /var/run/docker.sock
                        """));
        assertEquals(List.of(
                "services[0].init: must be a file path inside the repository (no '..', no leading '/')",
                "services[1].alias: 1-31 lowercase letters, digits or '-', starting with a letter (not reserved)",
                "env.PATH: reserved (SecureDev sets it)",
                "env.NPM_CONFIG_REGISTRY: reserved (SecureDev sets it)",
                "env.LD_PRELOAD: reserved (SecureDev sets it)",
                "env.SOCK: the Docker socket is never available"), refused.getProblems());
    }

    @Test
    void yamlTricksAndLimitsAreRefused() {
        assertThrows(ProjectServicesFileRejectedException.class,
                () -> reader.readServicesFile("services: !!javax.script.ScriptEngineManager [x]\n"), "no custom types");
        assertThrows(ProjectServicesFileRejectedException.class, () -> reader.readServicesFile("""
                a: &a [x, x, x, x, x, x, x, x]
                b: &b [*a, *a, *a, *a, *a, *a]
                c: [*b, *b, *b, *b, *b, *b]
                """), "no aliases of collections");
        assertThrows(ProjectServicesFileRejectedException.class,
                () -> reader.readServicesFile("env:\n  A: x\n  A: y\n"), "no duplicate keys");
        assertThrows(ProjectServicesFileRejectedException.class,
                () -> reader.readServicesFile("env: {}\n---\nenv: {}\n"), "one document");
        assertThrows(ProjectServicesFileRejectedException.class,
                () -> reader.readServicesFile("x: \"" + "a".repeat(70_000) + "\"\n"), "64 KB");
        assertThrows(ProjectServicesFileRejectedException.class, () -> reader.readServicesFile("- just\n- a list\n"));
        ProjectServicesFileRejectedException tooMany = assertThrows(ProjectServicesFileRejectedException.class,
                () -> reader.readServicesFile("services:\n" + "  - name: redis:7\n".repeat(5)));
        assertTrue(tooMany.getProblems().contains("services: at most 4 services"));
        assertTrue(tooMany.getProblems().contains("services[1].alias: used twice"));
    }
}
