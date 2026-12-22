package com.securedev.backend.packages;

import java.util.Optional;

/**
 * Runs the package gateway (nginx) and the npm cache (Verdaccio) as SecureDev service containers, with their
 * networks: egress (internet: gateway + Verdaccio), packages-backend (internal: gateway ↔ Verdaccio).
 * Does nothing when securedev.packages.enabled=false.
 */
public interface PackageProxyService {

    /**
     * Creates the networks, (re)starts Verdaccio and then the gateway, reconnects the gateway to every existing
     * workspace network (alias "packages"), and waits until both are healthy. Audits PACKAGE_PROXY_STARTED.
     *
     * @return true if both are running and healthy
     */
    boolean ensurePackageProxiesRunning();

    /**
     * Restarts a proxy that is unhealthy, stopped or missing (audits PACKAGE_PROXY_UNHEALTHY first).
     * Never throws: Docker failures are logged.
     *
     * @return the number of proxies restarted
     */
    int restartUnhealthyPackageProxies();

    /** The running gateway's container id (workspace networks connect it), if any. */
    Optional<String> findPackageGatewayContainerId();
}
