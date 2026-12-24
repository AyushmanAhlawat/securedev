package com.securedev.backend.packages;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * J1.8: the installer's restricted route to the internet through the package gateway (see InstallerEgressProperties).
 */
public interface InstallerEgress {

    /** The installer's network and its "host:gateway-ip" entries (only the allowed hosts resolve, to the gateway). */
    record Route(String networkName, List<String> extraHosts) {
    }

    /** Before the gateway starts: the installer network and the gateway's stream config in its storage folder. */
    void prepare(Path gatewayStorage);

    /** After the gateway started: it joins the installer network. */
    void attach(String gatewayContainerId);

    /** Empty when unrestricted (or the gateway is not running: then installs fail rather than go out directly). */
    Optional<Route> route();

    boolean restricted();
}
