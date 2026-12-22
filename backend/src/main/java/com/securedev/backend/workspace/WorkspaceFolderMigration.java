package com.securedev.backend.workspace;

/**
 * Feature O1: moves the folders from before Feature O (workspaces, git stores, mirrors, caches, service data at the
 * old roots) into the migrated company's folder, data/&lt;companyId&gt;/&lt;kind&gt;/. Runs once at start-up, before the
 * other start-up jobs; a second run finds the old roots empty.
 */
public interface WorkspaceFolderMigration {

    /** @return how many folders were moved */
    int moveLegacyFoldersIntoCompanyFolder();
}
