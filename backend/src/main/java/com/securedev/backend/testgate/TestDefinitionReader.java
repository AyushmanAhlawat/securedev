package com.securedev.backend.testgate;

import java.util.Map;
import java.util.Optional;

/**
 * Feature T: the {@code test:} section of .securedev/services.yaml (and the body of PUT …/tests, same rules):
 * <pre>
 * test:
 *   commands: [npm test]      # 1..10 commands, run one after another
 *   folder: frontend          # optional, relative to the workspace
 *   timeoutMinutes: 10        # optional, 1..60 (default 10)
 * </pre>
 */
public interface TestDefinitionReader {

    /** @throws TestDefinitionRejectedException with every problem found */
    TestDefinition readTestDefinition(Object rawTestSection);

    /**
     * A proposal from the repository's root build files when it has no test section: package.json with a "test"
     * script → {@code npm test}; Cargo.toml → {@code cargo test}; pom.xml → {@code mvn -q test}.
     *
     * @param rootFiles file name → content (only the files that exist)
     */
    Optional<TestDefinition> detectFromBuildFiles(Map<String, String> rootFiles);
}
