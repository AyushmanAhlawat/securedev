package com.securedev.backend.workspace;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

@Component
public class WorkspaceGitLocksImpl implements WorkspaceGitLocks {

    private final Map<String, ReentrantLock> workspaceGitLocks = new ConcurrentHashMap<>();

    @Override
    public <T> T withWorkspaceGitLock(String workspaceId, Supplier<T> gitAction) {
        ReentrantLock workspaceGitLock = workspaceGitLocks.computeIfAbsent(workspaceId, id -> new ReentrantLock());
        workspaceGitLock.lock();
        try {
            return gitAction.get();
        } finally {
            workspaceGitLock.unlock();
        }
    }
}
