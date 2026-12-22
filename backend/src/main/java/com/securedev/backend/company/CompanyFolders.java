package com.securedev.backend.company;

import java.nio.file.Path;

/**
 * Feature O1: every company's files live in their own folder, data/&lt;companyId&gt;/&lt;kind&gt;/…, so nothing of one company
 * is ever next to another's. The toolchain and package stores stay shared (no company data in them).
 */
public interface CompanyFolders {

    String WORKSPACES = "workspaces";
    String GIT_WORKSPACE_STORES = "git-workspace-stores";
    String GIT_MIRRORS = "git-mirrors";
    String WORKSPACE_CACHES = "workspace-caches";
    String SERVICE_DATA = "service-data";

    /** data/&lt;companyId&gt;/&lt;kind&gt; (absolute, normalized; not created here). */
    Path folderOf(Long companyId, String kind);

    /** The same folder for the current company ({@link CompanyContext}). */
    Path currentCompanyFolderOf(String kind);

    /** The folder holding every company's folder. */
    Path dataRootDirectory();

    /** True if the path is a company's git store or mirror folder, or inside one (never mounted into a container). */
    boolean isInsideAnyGitFolder(Path path);
}
