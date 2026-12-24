package com.securedev.backend.deploy;

import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * J1: one Docker network per workspace (plus the gateways' and previews'): the daemon's default-address-pools must
 * hold enough networks. Docker's built-in pools hold about 31. A WARN (SecureDev still starts).
 */
@Component
public class AddressPoolCheck implements StartupCheck {

    static final String NAME = "address-pools";
    static final int DOCKER_DEFAULT_NETWORKS = 31;

    private final DeploymentProperties deploymentProperties;
    private final ObjectMapper objectMapper;

    public AddressPoolCheck(DeploymentProperties deploymentProperties, ObjectMapper objectMapper) {
        this.deploymentProperties = deploymentProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public List<Result> run() {
        Optional<Path> daemonConfig = daemonConfigPath();
        int networks;
        String source;
        if (daemonConfig.isEmpty()) {
            networks = DOCKER_DEFAULT_NETWORKS;
            source = "Docker's default pools (no daemon.json)";
        } else {
            try {
                networks = networksIn(objectMapper.readTree(Files.readString(daemonConfig.get())));
                source = daemonConfig.get().getFileName().toString();
            } catch (IOException | JacksonException unreadable) {
                return List.of(Result.warn(NAME, "daemon.json could not be read"));
            }
        }
        int needed = deploymentProperties.minWorkspaceNetworks();
        return List.of(networks >= needed
                ? Result.pass(NAME, networks + " networks in " + source)
                : Result.warn(NAME, "only " + networks + " networks in " + source + " (need " + needed
                        + "): add default-address-pools (deploy/docker/daemon.json)"));
    }

    /** Networks the default-address-pools hold: per pool 2^(size − base prefix). Missing pools = Docker's default. */
    static int networksIn(JsonNode daemonJson) {
        JsonNode pools = daemonJson.path("default-address-pools");
        if (!pools.isArray() || pools.isEmpty()) {
            return DOCKER_DEFAULT_NETWORKS;
        }
        long total = 0;
        for (JsonNode pool : pools) {
            String base = pool.path("base").asString("");
            int size = pool.path("size").asInt(-1);
            int slash = base.indexOf('/');
            if (slash < 0 || size < 0) {
                continue;
            }
            int prefix = Integer.parseInt(base.substring(slash + 1));
            if (size >= prefix && size - prefix < 31) {
                total += 1L << (size - prefix);
            }
        }
        return (int) Math.min(total, Integer.MAX_VALUE);
    }

    private Optional<Path> daemonConfigPath() {
        if (!deploymentProperties.dockerDaemonConfig().isBlank()) {
            return Optional.of(Path.of(deploymentProperties.dockerDaemonConfig())).filter(Files::isRegularFile);
        }
        for (Path candidate : List.of(Path.of(System.getProperty("user.home"), ".config/docker/daemon.json"),
                Path.of("/etc/docker/daemon.json"))) {
            if (Files.isRegularFile(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }
}
