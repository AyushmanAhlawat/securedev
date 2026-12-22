package com.securedev.backend.runtime;

import java.util.List;

/**
 * A Docker network labelled managed-by=securedev.
 *
 * @param role        value of the securedev.role label (null if missing)
 * @param workspaceId value of the securedev.workspace-id label (workspace networks only)
 * @param companyId   value of the securedev.company label (workspace networks only; null if missing)
 * @param subnets     the network's IPv4 subnets, e.g. "172.30.4.0/24" (maps a gateway log source to a network)
 */
public record ManagedNetworkSummary(String networkId, String networkName, String role, String workspaceId,
                                    Long companyId, boolean internal, List<String> subnets) {

    public ManagedNetworkSummary {
        subnets = subnets == null ? List.of() : List.copyOf(subnets);
    }
}
