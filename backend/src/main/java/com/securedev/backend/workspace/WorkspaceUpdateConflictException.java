package com.securedev.backend.workspace;

import java.util.List;

/** An update from the default branch hit conflicts and was rolled back; answered as 409 with the paths. */
public class WorkspaceUpdateConflictException extends RuntimeException {

    public static final String SAFE_MESSAGE =
            "Your commits conflict with the default branch; the update was cancelled and nothing was changed";

    /** Already filtered to the caller's shared folder. */
    private final List<String> visibleConflictingPaths;

    public WorkspaceUpdateConflictException(List<String> visibleConflictingPaths) {
        super(SAFE_MESSAGE);
        this.visibleConflictingPaths = List.copyOf(visibleConflictingPaths);
    }

    public List<String> getVisibleConflictingPaths() {
        return visibleConflictingPaths;
    }
}
