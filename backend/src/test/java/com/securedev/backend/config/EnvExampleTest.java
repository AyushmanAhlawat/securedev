package com.securedev.backend.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * backend/.env.example is the template for a local backend/.env: every variable the backend reads must be listed, and
 * no listed value may look like a real secret (the template is committed; .env never is).
 */
class EnvExampleTest {

    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([A-Z][A-Z0-9_]*)(?::[^}]*)?}");
    private static final List<Pattern> SECRET_LOOKING = List.of(
            Pattern.compile("^(Iv|Ov)[0-9A-Za-z.]{6,}"),                  // GitHub App / OAuth App client ids
            Pattern.compile("gh[pousr]_[0-9A-Za-z]{10,}|github_pat_"),  // GitHub tokens
            Pattern.compile("-----BEGIN"),                               // PEM keys
            Pattern.compile("[A-Za-z0-9+/]{43,}={0,2}"),                 // base64 of 32+ bytes
            Pattern.compile("[0-9a-f]{40,}"));                           // hex secrets (client secrets, hashes)
    private static final Pattern SENSITIVE_NAME = Pattern.compile("SECRET|PASSWORD|KEY$|TOKEN");

    @Test
    void everyVariableTheBackendReadsIsInTheTemplate() throws IOException {
        Set<String> used = new TreeSet<>();
        collect(Files.readString(Path.of("src/main/resources/application.properties")), used);
        try (Stream<Path> sources = Files.walk(Path.of("src/main/java"))) {
            for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                collect(Files.readString(source), used);
            }
        }
        Set<String> missing = new TreeSet<>(used);
        missing.removeAll(templateValues().keySet());
        assertTrue(missing.isEmpty(), "add to backend/.env.example: " + missing);
    }

    @Test
    void theTemplateHoldsNoSecretLookingValue() throws IOException {
        for (Map.Entry<String, String> line : templateValues().entrySet()) {
            for (Pattern secretLooking : SECRET_LOOKING) {
                assertTrue(!secretLooking.matcher(line.getValue()).find(),
                        line.getKey() + " in backend/.env.example looks like a real secret");
            }
            if (SENSITIVE_NAME.matcher(line.getKey()).find()) {
                assertEquals("", line.getValue(), line.getKey() + " must be empty in the template");
            }
        }
    }

    private static void collect(String text, Set<String> names) {
        Matcher matcher = VARIABLE.matcher(text);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
    }

    /** NAME=value lines (comments and blank lines skipped). */
    private static Map<String, String> templateValues() throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        for (String line : Files.readAllLines(Path.of(".env.example"))) {
            String trimmed = line.strip();
            int equals = trimmed.indexOf('=');
            if (trimmed.isEmpty() || trimmed.startsWith("#") || equals <= 0) {
                continue;
            }
            values.put(trimmed.substring(0, equals).strip(), trimmed.substring(equals + 1).strip());
        }
        return values;
    }
}
