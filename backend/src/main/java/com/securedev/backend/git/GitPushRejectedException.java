package com.securedev.backend.git;

/** The remote refused a push (e.g. non-fast-forward or a branch rule). Message is safe to log. */
public class GitPushRejectedException extends IllegalStateException {

    public GitPushRejectedException(String safeMessage) {
        super(safeMessage);
    }
}
