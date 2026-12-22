package com.securedev.backend.git;

import java.util.List;

/**
 * Paths changed between two commits (mirror or workspace). SERVER USE ONLY (counting per member folder): never send the names out.
 *
 * @param truncated true if there were more than the cap; paths then holds the first ones only
 */
public record GitChangedPathNames(List<String> paths, boolean truncated) {

    public GitChangedPathNames {
        paths = List.copyOf(paths);
    }

    @Override
    public String toString() {
        return "GitChangedPathNames[" + paths.size() + (truncated ? "+" : "") + " paths]";
    }
}
