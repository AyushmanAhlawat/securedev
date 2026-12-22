package com.securedev.backend.projectservices;

import java.util.List;

/**
 * Turns the SAFE subset of a docker-compose file into a services proposal: services whose image is on the
 * approved list, with their environment. Everything else (ports, volumes, build, networks, other images,
 * secret-looking values, …) is left out and listed by name, never by value.
 */
public interface ComposeImportReader {

    /** Looked up in this order on the default branch (root only). */
    List<String> COMPOSE_FILE_NAMES = List.of("compose.yaml", "compose.yml", "docker-compose.yaml", "docker-compose.yml");

    /**
     * @return the proposal (already valid by the services rules) and what was left out
     * @throws ProjectServicesFileRejectedException the file is not valid YAML or too big
     */
    ComposeImport readComposeFile(String composeYaml);

    record ComposeImport(ProjectServicesDefinition proposal, List<String> leftOut) {

        public ComposeImport {
            leftOut = List.copyOf(leftOut);
        }
    }
}
