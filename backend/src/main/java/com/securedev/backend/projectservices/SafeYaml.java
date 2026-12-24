package com.securedev.backend.projectservices;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.representer.Representer;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Plain YAML data only: no custom tags or Java types (SafeConstructor), no aliases of collections (no "billion
 * laughs"),
 * no duplicate keys, one document, size and depth limits. Parser messages are never passed on (they quote input).
 */
public final class SafeYaml {

    private SafeYaml() {
    }

    /** @return the top-level mapping */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> loadMapping(String yamlText, int maxBytes) {
        if (yamlText == null) {
            throw refused("file is empty");
        }
        if (yamlText.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw refused("file is larger than " + (maxBytes / 1024) + " KB");
        }
        LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setAllowDuplicateKeys(false);
        loaderOptions.setMaxAliasesForCollections(0);
        loaderOptions.setAllowRecursiveKeys(false);
        loaderOptions.setNestingDepthLimit(20);
        loaderOptions.setCodePointLimit(maxBytes);
        Yaml yaml = new Yaml(new SafeConstructor(loaderOptions), new Representer(new DumperOptions()),
                new DumperOptions(), loaderOptions);
        Object document;
        try {
            List<Object> documents = new java.util.ArrayList<>();
            yaml.loadAll(yamlText).forEach(documents::add);
            if (documents.size() != 1) {
                throw refused("exactly one YAML document is allowed");
            }
            document = documents.getFirst();
        } catch (YAMLException | ClassCastException | IllegalArgumentException invalidYaml) {
            if (invalidYaml instanceof ProjectServicesFileRejectedException rejected) {
                throw rejected;
            }
            throw refused("not valid YAML (or uses a feature that is not allowed)");
        }
        if (!(document instanceof Map<?, ?> mapping)) {
            throw refused("the top level must be a mapping");
        }
        for (Object key : mapping.keySet()) {
            if (!(key instanceof String)) {
                throw refused("every key must be text");
            }
        }
        return (Map<String, Object>) mapping;
    }

    private static ProjectServicesFileRejectedException refused(String problem) {
        return new ProjectServicesFileRejectedException(List.of(problem));
    }
}
