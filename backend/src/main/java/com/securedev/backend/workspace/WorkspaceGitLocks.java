package com.securedev.backend.workspace;

import java.util.function.Supplier;

/** One lock per workspace: two tasks never run git in the same work tree at once (index.lock). */
public interface WorkspaceGitLocks {

    <T> T withWorkspaceGitLock(String workspaceId, Supplier<T> gitAction);
}
