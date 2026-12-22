package com.securedev.backend.project;

import org.junit.jupiter.api.Test;

import static org.hibernate.validator.internal.util.Contracts.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectAccessGrantTest {

    private static ProjectAccessGrant memberGrant(String sharedFolderPath) {
        return new ProjectAccessGrant(1L, 2L, ProjectMemberRole.MEMBER, sharedFolderPath);
    }

    @Test
    void wholeProjectShareAllowsEveryPath() {
        ProjectAccessGrant grant = memberGrant(null);
        assertTrue(grant.allowsPath("README.md"));
        assertTrue(grant.allowsPath("src/App.java"));
    }

    @Test
    void folderShareAllowsTheFolderAndItsChildren() {
        ProjectAccessGrant grant = memberGrant("src");
        assertTrue(grant.allowsPath("src"));
        assertTrue(grant.allowsPath("src/App.java"));
        assertTrue(grant.allowsPath("src/payments/Pay.java"));
    }

    @Test
    void folderShareAllowsRootSoTheExplorerCanOpen() {
        ProjectAccessGrant grant = memberGrant("src");
        assertTrue(grant.allowsPath(""));
        assertTrue(grant.allowsPath(null));
    }

    @Test
    void folderShareBlocksFilesOutsideTheFolder() {
        ProjectAccessGrant grant = memberGrant("src");
        assertFalse(grant.allowsPath("README.md"));
        assertFalse(grant.allowsPath("docs/secret.md"));
    }

    @Test
    void folderShareBlocksLookAlikeFolderNames() {
        ProjectAccessGrant grant = memberGrant("src");
        assertFalse(grant.allowsPath("srcOld/secret.java"));
        assertFalse(grant.allowsPath("src2"));
    }
}