package com.securedev.backend.packages;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * J1.8: the toolchain installer's internet access ({@code securedev.installer-egress.*}). Restricted: the installer runs
 * on its own internal network and reaches ONLY these hosts, through the package gateway's TLS pass-through (SNI
 * allow-list; nothing is decrypted). Off (development default): the installer uses Docker's bridge network.
 *
 * @param restricted   on in production (a production start-up check warns when it is off)
 * @param allowedHosts exact host names the installer may reach on port 443 (mise's download and version hosts)
 */
@ConfigurationProperties(prefix = "securedev.installer-egress")
public record InstallerEgressProperties(
        @DefaultValue("false") boolean restricted,
        @DefaultValue({"nodejs.org", "github.com", "api.github.com", "codeload.github.com", "objects.githubusercontent.com",
                "release-assets.githubusercontent.com", "raw.githubusercontent.com", "mise-versions.jdx.dev",
                "mise-java.jdx.dev", "static.rust-lang.org", "archive.apache.org", "registry.npmjs.org"})
        List<String> allowedHosts
) {

    public InstallerEgressProperties {
        allowedHosts = allowedHosts == null ? List.of() : List.copyOf(allowedHosts);
        for (String host : allowedHosts) {
            if (!host.matches("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")) {
                throw new IllegalArgumentException("securedev.installer-egress.allowed-hosts: not a host name");
            }
        }
    }
}
