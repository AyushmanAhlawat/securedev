package com.securedev.backend.projectservices;

import java.util.Map;

/** Why a workspace's services failed (alias → fixed reason); durable, so it survives a restart. */
public interface WorkspaceServiceFailureStore {

    void recordFailure(String workspaceId, String serviceAlias, String safeReason);

    void clearFailure(String workspaceId, String serviceAlias);

    Map<String, String> failureReasons(String workspaceId);

    void clearWorkspace(String workspaceId);
}
