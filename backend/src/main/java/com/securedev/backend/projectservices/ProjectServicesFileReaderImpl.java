package com.securedev.backend.projectservices;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

@Component
public class ProjectServicesFileReaderImpl implements ProjectServicesFileReader {

    /** "test" is Feature T's section: read by the test definition reader, ignored here. */
    static final Set<String> TOP_LEVEL_KEYS = Set.of("services", "env", "setup", "run", "test");
    static final Set<String> SERVICE_KEYS = Set.of("name", "alias", "env", "init");
    static final Set<String> RUN_COMMAND_KEYS = Set.of("command", "port");
    /** Container settings people copy from compose files: refused with a clear message, never passed on. */
    static final Set<String> FORBIDDEN_KEYS = Set.of("privileged", "volumes", "volumes_from", "ports", "expose",
            "build", "network_mode", "network", "networks", "devices", "device_cgroup_rules", "cap_add", "cap_drop",
            "security_opt", "extra_hosts", "pid", "ipc", "uts", "userns_mode", "user", "group_add", "sysctls",
            "ulimits", "tmpfs", "image", "command", "entrypoint", "container_name", "hostname", "dns", "links",
            "env_file", "labels", "restart", "runtime", "secrets", "configs", "deploy", "mounts", "docker_socket");
    /** Names SecureDev sets itself (registry, homes, caches, PATH): a project cannot override them. */
    private static final Set<String> RESERVED_ENV_NAMES = Set.of("PATH", "HOME", "USER", "SHELL", "TERM", "LANG",
            "HOSTNAME", "LD_PRELOAD", "LD_LIBRARY_PATH", "LD_AUDIT", "XDG_CACHE_HOME", "TMPDIR",
            "NO_UPDATE_NOTIFIER", "PNPM_HOME", "CARGO_HOME", "CARGO_TARGET_DIR", "RUSTUP_HOME");
    private static final List<String> RESERVED_ENV_PREFIXES = List.of("NPM_CONFIG_", "YARN_", "COREPACK_", "MISE_",
            "CARGO_REGISTRIES_", "CARGO_SOURCE_", "CARGO_NET_", "CARGO_HTTP_", "SECUREDEV_");
    private static final Set<String> RESERVED_ALIASES = Set.of("packages", "workspace", "localhost", "verdaccio");
    private static final Pattern ENV_NAME = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,63}$");
    private static final Pattern ALIAS = Pattern.compile("^[a-z][a-z0-9-]{0,30}$");
    private static final Pattern RUN_NAME = Pattern.compile("^[a-z][a-z0-9-]{0,30}$");
    private static final Pattern REPO_RELATIVE_PATH = Pattern.compile("^[A-Za-z0-9._-]{1,100}(/[A-Za-z0-9._-]{1,100}){0,9}$");
    private static final int MAX_ENV_VALUE_LENGTH = 4096;
    private static final int MAX_COMMAND_LENGTH = 1000;

    private final ProjectServicesProperties projectServicesProperties;

    public ProjectServicesFileReaderImpl(ProjectServicesProperties projectServicesProperties) {
        this.projectServicesProperties = projectServicesProperties;
    }

    @Override
    public ProjectServicesDefinition readServicesFile(String yamlText) {
        return readServicesDefinition(SafeYaml.loadMapping(yamlText, MAX_FILE_BYTES));
    }

    @Override
    public ProjectServicesDefinition readServicesDefinition(Map<String, Object> rawDefinition) {
        List<String> problems = new ArrayList<>();
        if (rawDefinition == null) {
            throw new ProjectServicesFileRejectedException(List.of("the definition is empty"));
        }
        checkKeys(rawDefinition, TOP_LEVEL_KEYS, "", problems);
        List<ProjectServicesDefinition.ProjectServiceEntry> services = readServices(rawDefinition.get("services"), problems);
        Map<String, String> env = readEnv(rawDefinition.get("env"), "env", problems);
        List<String> setup = readSetup(rawDefinition.get("setup"), problems);
        Map<String, ProjectServicesDefinition.ProjectRunCommand> run = readRun(rawDefinition.get("run"), problems);
        ProjectServicesDefinition definition = new ProjectServicesDefinition(services, env, setup, run);
        if (definition.envValueCount() > projectServicesProperties.maxEnvValues()) {
            problems.add("at most " + projectServicesProperties.maxEnvValues() + " env values in total");
        }
        if (!problems.isEmpty()) {
            throw new ProjectServicesFileRejectedException(problems);
        }
        return definition;
    }

    private List<ProjectServicesDefinition.ProjectServiceEntry> readServices(Object rawServices, List<String> problems) {
        if (rawServices == null) {
            return List.of();
        }
        if (!(rawServices instanceof List<?> serviceList)) {
            problems.add("services: must be a list");
            return List.of();
        }
        if (serviceList.size() > projectServicesProperties.maxServices()) {
            problems.add("services: at most " + projectServicesProperties.maxServices() + " services");
        }
        List<ProjectServicesDefinition.ProjectServiceEntry> services = new ArrayList<>();
        Set<String> aliases = new HashSet<>();
        Set<Integer> ports = new HashSet<>();
        for (int index = 0; index < serviceList.size(); index++) {
            String position = "services[" + index + "]";
            if (!(serviceList.get(index) instanceof Map<?, ?> rawService)) {
                problems.add(position + ": must be a mapping");
                continue;
            }
            Map<String, Object> service = stringKeyed(rawService, position, problems);
            checkKeys(service, SERVICE_KEYS, position + ".", problems);
            String image = textOf(service.get("name"));
            if (image == null || !projectServicesProperties.approvedImages().containsKey(image)) {
                problems.add(position + ".name: image not on the approved list (allowed: "
                        + String.join(", ", new TreeSet<>(projectServicesProperties.approvedImages().keySet())) + ")");
                continue;
            }
            // All services share the workspace's localhost: one service per port.
            if (!ports.add(projectServicesProperties.approvedImages().get(image).port())) {
                problems.add(position + ".name: its port " + projectServicesProperties.approvedImages().get(image).port()
                        + " is already used by another service");
            }
            String alias = service.containsKey("alias") ? textOf(service.get("alias")) : image.substring(0, image.indexOf(':'));
            if (alias == null || !ALIAS.matcher(alias).matches() || RESERVED_ALIASES.contains(alias)) {
                problems.add(position + ".alias: 1-31 lowercase letters, digits or '-', starting with a letter (not reserved)");
            } else if (!aliases.add(alias)) {
                problems.add(position + ".alias: used twice");
            }
            Map<String, String> serviceEnv = readEnv(service.get("env"), position + ".env", problems);
            String init = null;
            if (service.containsKey("init")) {
                init = textOf(service.get("init"));
                if (!isRepoRelativeFile(init)) {
                    problems.add(position + ".init: must be a file path inside the repository (no '..', no leading '/')");
                }
            }
            services.add(new ProjectServicesDefinition.ProjectServiceEntry(image, alias, serviceEnv, init));
        }
        return services;
    }

    private Map<String, String> readEnv(Object rawEnv, String position, List<String> problems) {
        if (rawEnv == null) {
            return Map.of();
        }
        if (!(rawEnv instanceof Map<?, ?> rawEnvMap)) {
            problems.add(position + ": must be a mapping of NAME: value");
            return Map.of();
        }
        Map<String, String> env = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : stringKeyed(rawEnvMap, position, problems).entrySet()) {
            String name = entry.getKey();
            String entryPosition = position + "." + name;
            if (!ENV_NAME.matcher(name).matches()) {
                problems.add(position + ": invalid env name");
                continue;
            }
            if (isReserved(name)) {
                problems.add(entryPosition + ": reserved (SecureDev sets it)");
                continue;
            }
            Object rawValue = entry.getValue();
            if (!(rawValue instanceof String || rawValue instanceof Number || rawValue instanceof Boolean)) {
                problems.add(entryPosition + ": must be text, a number or true/false");
                continue;
            }
            String value = String.valueOf(rawValue);
            if (value.length() > MAX_ENV_VALUE_LENGTH || value.indexOf('\0') >= 0 || value.indexOf('\n') >= 0
                    || value.indexOf('\r') >= 0) {
                problems.add(entryPosition + ": at most " + MAX_ENV_VALUE_LENGTH + " characters on one line");
                continue;
            }
            if (value.toLowerCase(Locale.ROOT).contains("docker.sock")) {
                problems.add(entryPosition + ": the Docker socket is never available");
                continue;
            }
            Optional<String> secretReason = DevEnvValues.refusalReason(value);
            if (secretReason.isPresent()) {
                problems.add(entryPosition + ": " + secretReason.get());
                continue;
            }
            env.put(name, value);
        }
        return env;
    }

    private List<String> readSetup(Object rawSetup, List<String> problems) {
        if (rawSetup == null) {
            return List.of();
        }
        if (!(rawSetup instanceof List<?> setupList)) {
            problems.add("setup: must be a list of commands");
            return List.of();
        }
        if (setupList.size() > projectServicesProperties.maxSetupCommands()) {
            problems.add("setup: at most " + projectServicesProperties.maxSetupCommands() + " commands");
        }
        List<String> setup = new ArrayList<>();
        for (int index = 0; index < setupList.size(); index++) {
            String command = textOf(setupList.get(index));
            if (command == null || command.isBlank() || command.length() > MAX_COMMAND_LENGTH
                    || command.indexOf('\0') >= 0) {
                problems.add("setup[" + index + "]: 1-" + MAX_COMMAND_LENGTH + " characters of text");
                continue;
            }
            setup.add(command);
        }
        return setup;
    }

    private Map<String, ProjectServicesDefinition.ProjectRunCommand> readRun(Object rawRun, List<String> problems) {
        if (rawRun == null) {
            return Map.of();
        }
        if (!(rawRun instanceof Map<?, ?> rawRunMap)) {
            problems.add("run: must be a mapping of name: {command, port}");
            return Map.of();
        }
        if (rawRunMap.size() > projectServicesProperties.maxRunCommands()) {
            problems.add("run: at most " + projectServicesProperties.maxRunCommands() + " commands");
        }
        Map<String, ProjectServicesDefinition.ProjectRunCommand> run = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : stringKeyed(rawRunMap, "run", problems).entrySet()) {
            String position = "run." + entry.getKey();
            if (!RUN_NAME.matcher(entry.getKey()).matches()) {
                problems.add("run: invalid name (1-31 lowercase letters, digits or '-')");
                continue;
            }
            if (!(entry.getValue() instanceof Map<?, ?> rawRunCommand)) {
                problems.add(position + ": must be a mapping with command and port");
                continue;
            }
            Map<String, Object> runCommand = stringKeyed(rawRunCommand, position, problems);
            checkKeys(runCommand, RUN_COMMAND_KEYS, position + ".", problems);
            String command = textOf(runCommand.get("command"));
            Object rawPort = runCommand.get("port");
            if (command == null || command.isBlank() || command.length() > MAX_COMMAND_LENGTH || command.indexOf('\0') >= 0) {
                problems.add(position + ".command: 1-" + MAX_COMMAND_LENGTH + " characters of text");
                continue;
            }
            if (!(rawPort instanceof Integer port) || port < 1024 || port > 65535) {
                problems.add(position + ".port: a number from 1024 to 65535");
                continue;
            }
            run.put(entry.getKey(), new ProjectServicesDefinition.ProjectRunCommand(command, port));
        }
        return run;
    }

    /** Forbidden keys get their own message; anything else unknown is refused too. Key names only. */
    private static void checkKeys(Map<String, Object> mapping, Set<String> allowedKeys, String position,
                                  List<String> problems) {
        for (String key : mapping.keySet()) {
            if (allowedKeys.contains(key)) {
                continue;
            }
            String shownKey = key.length() > 40 ? key.substring(0, 40) + "…" : key;
            problems.add(position + shownKey + (FORBIDDEN_KEYS.contains(key.toLowerCase(Locale.ROOT))
                    ? ": not allowed in SecureDev" : ": unknown key"));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> stringKeyed(Map<?, ?> mapping, String position, List<String> problems) {
        for (Object key : mapping.keySet()) {
            if (!(key instanceof String)) {
                problems.add(position + ": every key must be text");
                return Map.of();
            }
        }
        return (Map<String, Object>) mapping;
    }

    private static String textOf(Object value) {
        return value instanceof String text ? text : null;
    }

    private static boolean isReserved(String envName) {
        String upperName = envName.toUpperCase(Locale.ROOT);
        return RESERVED_ENV_NAMES.contains(upperName) || RESERVED_ENV_PREFIXES.stream().anyMatch(upperName::startsWith);
    }

    static boolean isRepoRelativeFile(String path) {
        if (path == null || !REPO_RELATIVE_PATH.matcher(path).matches()) {
            return false;
        }
        for (String segment : path.split("/")) {
            if (segment.equals(".") || segment.equals("..") || segment.equalsIgnoreCase(".git")) {
                return false;
            }
        }
        return true;
    }
}
