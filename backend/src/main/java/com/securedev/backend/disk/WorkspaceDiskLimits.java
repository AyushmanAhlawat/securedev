package com.securedev.backend.disk;

/** J5.1: refuses growth of a workspace (or one of its services) that the last scan found over its limit. */
public interface WorkspaceDiskLimits {

    String WORKSPACE_OVER_LIMIT_MESSAGE = "This workspace is over its disk limit. Delete files you don't need "
            + "(build output, dependencies you can reinstall) and try again.";
    String SERVICE_OVER_LIMIT_MESSAGE = "Its data folder is over the disk limit; clear the service's data or ask the "
            + "project owner";

    /** In the current company. @throws org.springframework.web.server.ResponseStatusException 507 when over */
    void requireRoomToWrite(String workspaceId);

    /** In the current company. */
    boolean serviceDataOverLimit(String workspaceId, String serviceAlias);

    /** No limits (unit tests that build services by hand). */
    static WorkspaceDiskLimits none() {
        return new WorkspaceDiskLimits() {
            @Override
            public void requireRoomToWrite(String workspaceId) {
            }

            @Override
            public boolean serviceDataOverLimit(String workspaceId, String serviceAlias) {
                return false;
            }
        };
    }
}
