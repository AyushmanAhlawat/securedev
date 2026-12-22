package com.securedev.backend.projectservices;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** The failure store without a database, for tests that build the services runner by hand. */
public class InMemoryWorkspaceServiceFailureStore implements WorkspaceServiceFailureStore {

    private final Map<String, Map<String, String>> reasonsByWorkspace = new ConcurrentHashMap<>();

    @Override
    public void recordFailure(String workspaceId, String serviceAlias, String safeReason) {
        reasonsByWorkspace.computeIfAbsent(workspaceId, ignored -> new ConcurrentHashMap<>()).put(serviceAlias, safeReason);
    }

    @Override
    public void clearFailure(String workspaceId, String serviceAlias) {
        reasonsByWorkspace.getOrDefault(workspaceId, new ConcurrentHashMap<>()).remove(serviceAlias);
    }

    @Override
    public Map<String, String> failureReasons(String workspaceId) {
        return new TreeMap<>(reasonsByWorkspace.getOrDefault(workspaceId, Map.of()));
    }

    @Override
    public void clearWorkspace(String workspaceId) {
        reasonsByWorkspace.remove(workspaceId);
    }
}
