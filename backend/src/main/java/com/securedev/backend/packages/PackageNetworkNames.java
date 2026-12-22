package com.securedev.backend.packages;

/** Names and roles of the Docker networks and containers of the package gateway (Feature I2). */
public final class PackageNetworkNames {

    /** Internet access: the gateway and Verdaccio only. */
    public static final String EGRESS_NETWORK = "securedev-egress";
    /** Internal: gateway ↔ Verdaccio. */
    public static final String PACKAGES_BACKEND_NETWORK = "securedev-packages-backend";

    public static final String EGRESS_ROLE = "egress";
    public static final String PACKAGES_BACKEND_ROLE = "packages-backend";
    /** One internal network per workspace: that workspace's container + the gateway. */
    public static final String WORKSPACE_NETWORK_ROLE = "workspace";

    public static final String GATEWAY_ROLE = "package-gateway";
    public static final String NPM_PROXY_ROLE = "npm-proxy";

    /** The gateway's DNS name inside every workspace network. */
    public static final String GATEWAY_ALIAS = "packages";
    /** Verdaccio's DNS name on the backend network (the gateway's nginx config uses it). */
    public static final String NPM_PROXY_ALIAS = "verdaccio";

    /** "securedev-&lt;workspaceId&gt;", e.g. "securedev-ws-26c379ea" (the spec factory accepts no other name). */
    public static String workspaceNetworkOf(String workspaceId) {
        return "securedev-" + workspaceId;
    }

    private PackageNetworkNames() {
    }
}
