package com.securedev.backend.packages;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.runtime.ManagedNetworkSummary;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiPredicate;

@Service
public class WorkspacePackageNetworkServiceImpl implements WorkspacePackageNetworkService {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspacePackageNetworkServiceImpl.class);

    private final PackageProxyProperties packageProxyProperties;
    private final PackageProxyService packageProxyService;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final CompanyContext companyContext;

    public WorkspacePackageNetworkServiceImpl(PackageProxyProperties packageProxyProperties,
                                              PackageProxyService packageProxyService,
                                              WorkspaceContainerRuntime workspaceContainerRuntime,
                                              CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.packageProxyProperties = packageProxyProperties;
        this.packageProxyService = packageProxyService;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
    }

    @Override
    public Optional<String> prepareWorkspaceNetwork(String workspaceId) {
        if (!packageProxyProperties.enabled()) {
            return Optional.empty();
        }
        String networkName = PackageNetworkNames.workspaceNetworkOf(workspaceId);
        // Internal: no route to the internet, the host, or any other network.
        workspaceContainerRuntime.createNetwork(networkName, true, Map.of(
                WorkspaceContainerLabels.ROLE, PackageNetworkNames.WORKSPACE_NETWORK_ROLE,
                WorkspaceContainerLabels.WORKSPACE_ID, workspaceId,
                WorkspaceContainerLabels.COMPANY, String.valueOf(companyContext.requireCompanyId())));
        Optional<String> gatewayContainerId = packageProxyService.findPackageGatewayContainerId();
        if (gatewayContainerId.isPresent()) {
            workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId.get(), networkName,
                    List.of(PackageNetworkNames.GATEWAY_ALIAS));
        } else {
            LOGGER.warn("Package gateway is not running: workspace {} has no package access until it starts", workspaceId);
        }
        return Optional.of(networkName);
    }

    @Override
    public void removeWorkspaceNetwork(String workspaceId) {
        workspaceContainerRuntime.removeNetwork(PackageNetworkNames.workspaceNetworkOf(workspaceId));
    }

    @Override
    public int removeOrphanWorkspaceNetworks(BiPredicate<Long, String> workspaceExists) {
        int removedCount = 0;
        for (ManagedNetworkSummary managedNetwork : workspaceContainerRuntime.findManagedNetworks()) {
            String workspaceId = managedNetwork.workspaceId();
            boolean workspaceNetwork = PackageNetworkNames.WORKSPACE_NETWORK_ROLE.equals(managedNetwork.role())
                    && workspaceId != null
                    && managedNetwork.networkName().equals(PackageNetworkNames.workspaceNetworkOf(workspaceId));
            // Without a company label it is from before Feature O: removed, created again labelled on next use.
            if (workspaceNetwork && (managedNetwork.companyId() == null
                    || !workspaceExists.test(managedNetwork.companyId(), workspaceId))) {
                workspaceContainerRuntime.removeNetwork(managedNetwork.networkName());
                removedCount++;
            }
        }
        return removedCount;
    }
}
