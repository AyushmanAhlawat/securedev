package com.securedev.backend.packages;

import com.securedev.backend.runtime.ManagedNetworkSummary;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
public class InstallerEgressImpl implements InstallerEgress {

    /** Internal (no route anywhere): the installer containers and the gateway only; "-&lt;instance id&gt;" appended. */
    public static final String INSTALLER_EGRESS_NETWORK_PREFIX = "securedev-installer-egress-";
    static final String INSTALLER_EGRESS_ROLE = "installer-egress";
    static final String CONFIG_FOLDER = "egress";
    static final String CONFIG_FILE = "installer-egress.conf";

    private final InstallerEgressProperties installerEgressProperties;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final String networkName;
    private final String gatewayRole;

    @org.springframework.beans.factory.annotation.Autowired
    public InstallerEgressImpl(InstallerEgressProperties installerEgressProperties,
                               WorkspaceContainerRuntime workspaceContainerRuntime,
                               com.securedev.backend.runtime.RuntimeInstanceProperties runtimeInstanceProperties) {
        this(installerEgressProperties, workspaceContainerRuntime,
                INSTALLER_EGRESS_NETWORK_PREFIX + runtimeInstanceProperties.id(), PackageNetworkNames.GATEWAY_ROLE);
    }

    /** For tests: their own network and gateway (never the live ones). */
    InstallerEgressImpl(InstallerEgressProperties installerEgressProperties,
                        WorkspaceContainerRuntime workspaceContainerRuntime, String networkName, String gatewayRole) {
        this.installerEgressProperties = installerEgressProperties;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.networkName = networkName;
        this.gatewayRole = gatewayRole;
    }

    @Override
    public boolean restricted() {
        return installerEgressProperties.restricted();
    }

    @Override
    public void prepare(Path gatewayStorage) {
        Path configFile = gatewayStorage.resolve(CONFIG_FOLDER).resolve(CONFIG_FILE);
        try {
            Files.createDirectories(configFile.getParent());
            if (!restricted()) {
                Files.deleteIfExists(configFile);
                return;
            }
            workspaceContainerRuntime.createNetwork(networkName, true,
                    Map.of(WorkspaceContainerLabels.ROLE, INSTALLER_EGRESS_ROLE));
            List<String> subnets = workspaceContainerRuntime.findManagedNetworks().stream()
                    .filter(network -> networkName.equals(network.networkName()))
                    .findFirst().map(ManagedNetworkSummary::subnets).orElse(List.of());
            if (subnets.isEmpty()) {
                throw new IllegalStateException("The installer network has no IPv4 subnet");
            }
            Files.writeString(configFile, streamConfig(subnets, installerEgressProperties.allowedHosts()));
        } catch (IOException ioException) {
            throw new UncheckedIOException(ioException);
        }
    }

    /**
     * nginx stream: TLS passes through unchanged (ssl_preread reads only the server name); allowed names go to the
     * same name on port 443, everything else to a closed port; only the installer network may connect at all.
     */
    static String streamConfig(List<String> installerSubnets, List<String> allowedHosts) {
        StringBuilder config = new StringBuilder("# Written by SecureDev (J1.8): the installer's only way out.\n");
        config.append("map $ssl_preread_server_name $securedev_installer_upstream {\n    hostnames;\n    default 127.0.0.1:9;\n");
        allowedHosts.forEach(host -> config.append("    ").append(host).append(' ').append(host).append(":443;\n"));
        config.append("}\n\nserver {\n    listen 443;\n");
        installerSubnets.forEach(subnet -> config.append("    allow ").append(subnet).append(";\n"));
        config.append("    deny all;\n    ssl_preread on;\n    resolver 127.0.0.11 valid=30s ipv6=off;\n")
                .append("    proxy_connect_timeout 10s;\n    proxy_pass $securedev_installer_upstream;\n}\n");
        return config.toString();
    }

    @Override
    public void attach(String gatewayContainerId) {
        if (restricted()) {
            workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, networkName, List.of());
        }
    }

    @Override
    public Optional<Route> route() {
        if (!restricted()) {
            return Optional.empty();
        }
        Optional<String> gatewayAddress = workspaceContainerRuntime.findInfrastructureContainers(gatewayRole)
                .stream().filter(container -> container.running()).findFirst()
                .flatMap(gateway -> workspaceContainerRuntime.containerAddressOn(gateway.containerId(), networkName));
        if (gatewayAddress.isEmpty()) {
            throw new IllegalStateException("The package gateway is not on the installer network");
        }
        return Optional.of(new Route(networkName, installerEgressProperties.allowedHosts().stream()
                .map(host -> host + ":" + gatewayAddress.get()).toList()));
    }
}
