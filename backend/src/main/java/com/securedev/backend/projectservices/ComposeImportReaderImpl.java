package com.securedev.backend.projectservices;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class ComposeImportReaderImpl implements ComposeImportReader {

    private static final Set<String> IGNORED_TOP_LEVEL_KEYS = Set.of("version", "name");
    private static final List<String> REGISTRY_PREFIXES = List.of("docker.io/library/", "library/", "docker.io/");
    private static final Pattern ALIAS = Pattern.compile("^[a-z][a-z0-9-]{0,30}$");
    private static final Pattern SAFE_NAME = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private final ProjectServicesProperties projectServicesProperties;
    private final ProjectServicesFileReader projectServicesFileReader;

    public ComposeImportReaderImpl(ProjectServicesProperties projectServicesProperties,
                                   ProjectServicesFileReader projectServicesFileReader) {
        this.projectServicesProperties = projectServicesProperties;
        this.projectServicesFileReader = projectServicesFileReader;
    }

    @Override
    public ComposeImport readComposeFile(String composeYaml) {
        Map<String, Object> compose = SafeYaml.loadMapping(composeYaml, ProjectServicesFileReader.MAX_FILE_BYTES);
        List<String> leftOut = new ArrayList<>();
        for (String topLevelKey : compose.keySet()) {
            if (!topLevelKey.equals("services") && !IGNORED_TOP_LEVEL_KEYS.contains(topLevelKey)) {
                leftOut.add(shown(topLevelKey) + " (top level): not supported");
            }
        }
        List<Map<String, Object>> proposedServices = new ArrayList<>();
        if (compose.get("services") instanceof Map<?, ?> composeServices) {
            for (Map.Entry<?, ?> composeService : composeServices.entrySet()) {
                String serviceName = String.valueOf(composeService.getKey());
                if (!(composeService.getValue() instanceof Map<?, ?> serviceSettings)) {
                    leftOut.add("service " + shown(serviceName) + ": not a mapping");
                    continue;
                }
                proposeService(serviceName, serviceSettings, leftOut).ifPresent(proposedServices::add);
            }
        } else if (compose.containsKey("services")) {
            leftOut.add("services: not a mapping");
        }
        if (proposedServices.size() > projectServicesProperties.maxServices()) {
            leftOut.add("services after the first " + projectServicesProperties.maxServices() + ": over the limit");
            proposedServices = proposedServices.subList(0, projectServicesProperties.maxServices());
        }
        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("services", proposedServices);
        return new ComposeImport(projectServicesFileReader.readServicesDefinition(proposal), leftOut);
    }

    private java.util.Optional<Map<String, Object>> proposeService(String serviceName, Map<?, ?> serviceSettings,
                                                                    List<String> leftOut) {
        String prefix = "service " + shown(serviceName) + ": ";
        Object rawImage = serviceSettings.get("image");
        String image = rawImage instanceof String text ? normalizedImage(text) : null;
        if (image == null || !projectServicesProperties.approvedImages().containsKey(image)) {
            leftOut.add(prefix + (image == null ? "no image (build: is not supported)"
                    : "image " + shown(image) + " is not on the approved list"));
            return java.util.Optional.empty();
        }
        Map<String, Object> proposedService = new LinkedHashMap<>();
        proposedService.put("name", image);
        String alias = serviceName.toLowerCase(Locale.ROOT).replace('_', '-');
        if (ALIAS.matcher(alias).matches()) {
            proposedService.put("alias", alias);
        } else {
            leftOut.add(prefix + "name is not a valid alias (the image name is used instead)");
        }
        Map<String, Object> proposedEnv = new LinkedHashMap<>();
        environmentOf(serviceSettings.get("environment"), prefix, leftOut).forEach((envName, envValue) -> {
            // Each value is checked alone, so one bad value never drops the whole service.
            try {
                projectServicesFileReader.readServicesDefinition(Map.of("env", Map.of(envName, envValue)));
                proposedEnv.put(envName, envValue);
            } catch (ProjectServicesFileRejectedException refusedValue) {
                leftOut.add(prefix + "environment " + shown(envName) + ": left out ("
                        + (refusedValue.getProblems().isEmpty() ? "refused" : afterKey(refusedValue.getProblems().getFirst())) + ")");
            }
        });
        if (!proposedEnv.isEmpty()) {
            proposedService.put("env", proposedEnv);
        }
        for (Object settingKey : serviceSettings.keySet()) {
            String setting = String.valueOf(settingKey);
            if (setting.equals("image") || setting.equals("environment")) {
                continue;
            }
            leftOut.add(prefix + shown(setting) + (setting.equals("ports")
                    ? ": left out (services are reachable on localhost inside the workspace)"
                    : ": not supported"));
        }
        return java.util.Optional.of(proposedService);
    }

    /** "KEY: value" mapping or ["KEY=value", "KEY"] list; entries without a value are left out. */
    private static Map<String, String> environmentOf(Object rawEnvironment, String prefix, List<String> leftOut) {
        Map<String, String> environment = new LinkedHashMap<>();
        if (rawEnvironment instanceof Map<?, ?> environmentMap) {
            environmentMap.forEach((name, value) -> {
                if (value == null) {
                    leftOut.add(prefix + "environment " + shown(String.valueOf(name)) + ": no value (taken from the host)");
                } else {
                    environment.put(String.valueOf(name), String.valueOf(value));
                }
            });
        } else if (rawEnvironment instanceof List<?> environmentList) {
            for (Object entry : environmentList) {
                String text = String.valueOf(entry);
                int equalsSign = text.indexOf('=');
                if (equalsSign <= 0) {
                    leftOut.add(prefix + "environment " + shown(text) + ": no value (taken from the host)");
                } else {
                    environment.put(text.substring(0, equalsSign), text.substring(equalsSign + 1));
                }
            }
        } else if (rawEnvironment != null) {
            leftOut.add(prefix + "environment: not a mapping or list");
        }
        return environment;
    }

    private static String normalizedImage(String image) {
        String normalized = image.trim().toLowerCase(Locale.ROOT);
        for (String registryPrefix : REGISTRY_PREFIXES) {
            if (normalized.startsWith(registryPrefix)) {
                normalized = normalized.substring(registryPrefix.length());
            }
        }
        return normalized;
    }

    /** Names are shown, but only when they look like names (never a pasted value). */
    private static String shown(String name) {
        return SAFE_NAME.matcher(name).matches() || name.matches("^[A-Za-z0-9._/:-]{1,80}$") ? name : "(unnamed)";
    }

    /** "env.X: looks like…" → "looks like…" */
    private static String afterKey(String problem) {
        int colon = problem.indexOf(": ");
        return colon < 0 ? problem : problem.substring(colon + 2);
    }
}
