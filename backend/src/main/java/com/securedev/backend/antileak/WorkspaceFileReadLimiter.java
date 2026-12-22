package com.securedev.backend.antileak;

/**
 * Slows down and flags mass reading of workspace files (e.g. a script copying the whole repo).
 * Called before every file read, after the access and path checks.
 */
public interface WorkspaceFileReadLimiter {

    /**
     * Counts one read by this user. Over the per-minute limit → 429 and FILE_READ_LIMITED (audited once per
     * minute). Reaching the distinct-file threshold → one BULK_READ_SUSPECTED per window (the read goes on).
     *
     * @param normalizedRelativePath workspace-relative path of the file (only used to count distinct files)
     * @throws org.springframework.web.server.ResponseStatusException 429 if the user is over the limit
     */
    void recordFileRead(Long userAccountId, Long sharedProjectId, String normalizedRelativePath);
}
