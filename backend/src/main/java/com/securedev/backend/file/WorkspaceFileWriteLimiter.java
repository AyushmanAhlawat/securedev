package com.securedev.backend.file;

/** Feature C2: a per-user limit on file writes (save, create, rename, delete). */
public interface WorkspaceFileWriteLimiter {

    /** @throws com.securedev.backend.config.TooManyRequestsException 429 with Retry-After when over the limit */
    void recordFileWrite(Long userAccountId);
}
