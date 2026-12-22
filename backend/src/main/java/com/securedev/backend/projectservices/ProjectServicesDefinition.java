package com.securedev.backend.projectservices;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A project's services definition after validation (from .securedev/services.yaml, a compose import, or the
 * owner's PUT). Env values are DEV values: never logged, never audited; toString shows counts only.
 *
 * @param services dev databases/caches from the approved image list
 * @param env      workspace env values (name → dev value)
 * @param setup    one-time setup commands (run as "dev" in the workspace)
 * @param run      named run commands with their port (app preview, later)
 */
public record ProjectServicesDefinition(
        List<ProjectServiceEntry> services,
        Map<String, String> env,
        List<String> setup,
        Map<String, ProjectRunCommand> run
) {

    public ProjectServicesDefinition {
        services = services == null ? List.of() : List.copyOf(services);
        env = env == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(env));
        setup = setup == null ? List.of() : List.copyOf(setup);
        run = run == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(run));
    }

    public static ProjectServicesDefinition empty() {
        return new ProjectServicesDefinition(List.of(), Map.of(), List.of(), Map.of());
    }

    /** Workspace env + every service's env. */
    public int envValueCount() {
        return env.size() + services.stream().mapToInt(service -> service.env().size()).sum();
    }

    /** Counts only, e.g. for the audit log: "2 services, 3 env values, 1 setup commands, 0 run commands". */
    public String describeCounts() {
        return services.size() + " services, " + envValueCount() + " env values, " + setup.size()
                + " setup commands, " + run.size() + " run commands";
    }

    @Override
    public String toString() {
        return "ProjectServicesDefinition[" + describeCounts() + "]";
    }

    /**
     * @param image "name:tag" from the approved list
     * @param alias the service's name in the workspace (unique per project)
     * @param init  optional repo-relative file (e.g. a seed script), mounted read-only
     */
    public record ProjectServiceEntry(String image, String alias, Map<String, String> env, String init) {

        public ProjectServiceEntry {
            env = env == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(env));
        }

        @Override
        public String toString() {
            return "ProjectServiceEntry[" + image + " as " + alias + ", " + env.size() + " env values]";
        }
    }

    public record ProjectRunCommand(String command, int port) {
    }
}
