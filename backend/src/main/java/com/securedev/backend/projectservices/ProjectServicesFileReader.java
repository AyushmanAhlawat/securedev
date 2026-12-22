package com.securedev.backend.projectservices;

import java.util.Map;

/**
 * Reads a project's services definition with ONLY the allowed keys (decision 2): services[].name (approved
 * image:tag), services[].alias, services[].env, services[].init (repo-relative file); top-level env, setup, run.
 * Everything else (privileged, volumes/host mounts, build, ports, network_mode, devices, cap_add, extra_hosts,
 * the Docker socket, unknown keys) is refused. Env values that look like real secrets are refused.
 */
public interface ProjectServicesFileReader {

    /** In the repo's default branch, read from the mirror only. */
    String SERVICES_FILE_PATH = ".securedev/services.yaml";

    int MAX_FILE_BYTES = 64 * 1024;

    /**
     * @throws ProjectServicesFileRejectedException with every problem found (keys and positions, never values)
     */
    ProjectServicesDefinition readServicesFile(String yamlText);

    /** The same rules for an already parsed definition (the owner's PUT body). */
    ProjectServicesDefinition readServicesDefinition(Map<String, Object> rawDefinition);
}
