package com.securedev.backend.terminal;

import java.util.Collection;
import java.util.function.Supplier;

/** For tests of the container service itself: no locking or pausing (WorkspaceWorkTreeGuardImplTest covers those). */
public final class PassThroughWorkTreeGuard implements WorkspaceWorkTreeGuard {

    @Override
    public <T> T whileContainerPaused(String workspaceId, Collection<String> checkedRelativePaths,
                                      Supplier<T> hostWork) {
        return hostWork.get();
    }

    @Override
    public <T> T withWorkTreeLock(String workspaceId, Supplier<T> work) {
        return work.get();
    }
}
