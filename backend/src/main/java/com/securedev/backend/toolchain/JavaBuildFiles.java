package com.securedev.backend.toolchain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * T-G1: a Java project's toolchain from its root files (after mise.toml / .tool-versions, which win): .java-version,
 * pom.xml (→ java + maven) or build.gradle(.kts) (→ java). The JDK is proposed as the pinned major that compiles the
 * project's release: up to 17 → 17, 18-21 → 21 (newer: none yet); no version found → 21.
 */
public final class JavaBuildFiles {

    /** Read in this order (first found wins for java). */
    public static final List<String> FILE_NAMES = List.of(".java-version", "pom.xml", "build.gradle", "build.gradle.kts");
    static final String DEFAULT_JAVA = "21";
    static final String MAVEN = "3.9";

    private static final List<Pattern> POM_RELEASE = List.of(
            Pattern.compile("<maven\\.compiler\\.release>\\s*([0-9]{1,2})\\s*<"),
            Pattern.compile("<java\\.version>\\s*(?:1\\.)?([0-9]{1,2})\\s*<"),
            Pattern.compile("<maven\\.compiler\\.source>\\s*(?:1\\.)?([0-9]{1,2})\\s*<"),
            Pattern.compile("<release>\\s*([0-9]{1,2})\\s*</release>"));
    private static final List<Pattern> GRADLE_RELEASE = List.of(
            Pattern.compile("JavaLanguageVersion\\.of\\(\\s*([0-9]{1,2})\\s*\\)"),
            Pattern.compile("JavaVersion\\.VERSION_(?:1_)?([0-9]{1,2})"),
            Pattern.compile("sourceCompatibility\\s*=\\s*['\"]?(?:1\\.)?([0-9]{1,2})"));
    private static final Pattern JAVA_VERSION_FILE = Pattern.compile("^\\s*(?:temurin-)?([0-9]{1,2})(?:[.+][^\\s]*)?\\s*$", Pattern.MULTILINE);

    private JavaBuildFiles() {
    }

    /** @param rootFiles file name → content (only the files that exist) @return tool → requested version */
    public static Map<String, String> propose(Map<String, String> rootFiles) {
        Map<String, String> proposed = new LinkedHashMap<>();
        Optional<Integer> release = Optional.empty();
        String javaVersionFile = rootFiles.get(".java-version");
        if (javaVersionFile != null) {
            release = first(javaVersionFile, List.of(JAVA_VERSION_FILE));
        }
        String pom = rootFiles.get("pom.xml");
        if (pom != null) {
            proposed.put(ToolchainToolNames.MAVEN, MAVEN);
            release = release.or(() -> first(pom, POM_RELEASE));
        }
        for (String gradleFile : List.of("build.gradle", "build.gradle.kts")) {
            String gradle = rootFiles.get(gradleFile);
            if (gradle != null) {
                Optional<Integer> known = release;
                release = known.or(() -> first(gradle, GRADLE_RELEASE));
            }
        }
        boolean javaProject = javaVersionFile != null || pom != null || rootFiles.containsKey("build.gradle")
                || rootFiles.containsKey("build.gradle.kts");
        if (javaProject) {
            pinnedMajorFor(release).ifPresent(major -> proposed.put(ToolchainToolNames.JAVA, major));
        }
        return proposed;
    }

    static Optional<String> pinnedMajorFor(Optional<Integer> release) {
        if (release.isEmpty()) {
            return Optional.of(DEFAULT_JAVA);
        }
        int major = release.get();
        return major <= 17 ? Optional.of("17") : major <= 21 ? Optional.of("21") : Optional.empty();
    }

    private static Optional<Integer> first(String content, List<Pattern> patterns) {
        for (Pattern pattern : patterns) {
            Matcher matcher = pattern.matcher(content);
            if (matcher.find()) {
                return Optional.of(Integer.parseInt(matcher.group(1)));
            }
        }
        return Optional.empty();
    }
}
