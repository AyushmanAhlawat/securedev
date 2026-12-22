package com.securedev.backend.file;

import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.audit.AuditService;
import org.mockito.Mockito;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspacePathScopeTest {

    @TempDir
    Path temporaryDirectory;

    private Path workspaceRootPath;

    /** Fake audit service: does nothing; this test only checks path rules. */
    private final WorkspacePathResolver workspacePathResolver =
            new WorkspacePathResolverImpl(null, null, Mockito.mock(AuditService.class));

    /**
     * Fake workspace:
     *   README.md
     *   src/App.java
     *   srcOld/Secret.java
     *   .git/config
     */
    @BeforeEach
    void createFakeWorkspace() throws Exception {
        workspaceRootPath = temporaryDirectory.toRealPath(); // macOS: /var -> /private/var
        Files.writeString(workspaceRootPath.resolve("README.md"), "readme");
        Files.createDirectories(workspaceRootPath.resolve("src"));
        Files.writeString(workspaceRootPath.resolve("src/App.java"), "class App {}");
        Files.createDirectories(workspaceRootPath.resolve("srcOld"));
        Files.writeString(workspaceRootPath.resolve("srcOld/Secret.java"), "secret");
        Files.createDirectories(workspaceRootPath.resolve(".git"));
        Files.writeString(workspaceRootPath.resolve(".git/config"), "token");
    }

    private WorkspaceAccessContext contextFor(ProjectMemberRole role, String sharedFolderPath) {
        return new WorkspaceAccessContext("ws-test",
                workspaceRootPath,
                new ProjectAccessGrant(1L, 2L, role, sharedFolderPath));
    }

    private HttpStatus statusOf(WorkspaceAccessContext context, String relativePath) {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> workspacePathResolver.requireReadablePath(context, relativePath));
        return HttpStatus.valueOf(exception.getStatusCode().value());
    }

    @Test
    void memberCanOpenFileInsideSharedFolder() {
        String checkedPath = workspacePathResolver.requireReadablePath(
                contextFor(ProjectMemberRole.MEMBER, "src"), "src/App.java");
        assertEquals("src/App.java", checkedPath);
    }

    @Test
    void memberIsBlockedOutsideSharedFolder() {
        WorkspaceAccessContext memberContext = contextFor(ProjectMemberRole.MEMBER, "src");
        assertEquals(HttpStatus.FORBIDDEN, statusOf(memberContext, "README.md"));
        assertEquals(HttpStatus.FORBIDDEN, statusOf(memberContext, "srcOld/Secret.java"));
        assertEquals(HttpStatus.FORBIDDEN, statusOf(memberContext, "src/../README.md"));
    }

    @Test
    void escapingTheWorkspaceIsRejected() {
        WorkspaceAccessContext ownerContext = contextFor(ProjectMemberRole.OWNER, null);
        assertEquals(HttpStatus.BAD_REQUEST, statusOf(ownerContext, "../outside.txt"));
        assertEquals(HttpStatus.BAD_REQUEST, statusOf(ownerContext, "src/../../outside.txt"));
        assertEquals(HttpStatus.BAD_REQUEST, statusOf(ownerContext, "/etc/passwd"));
    }

    @Test
    void gitFolderIsHiddenEvenFromOwner() {
        WorkspaceAccessContext ownerContext = contextFor(ProjectMemberRole.OWNER, null);
        assertEquals(HttpStatus.NOT_FOUND, statusOf(ownerContext, ".git/config"));
        assertEquals(HttpStatus.NOT_FOUND, statusOf(ownerContext, ".git"));
        // Feature H: any case, and even when ".." would normalize it away.
        assertEquals(HttpStatus.NOT_FOUND, statusOf(ownerContext, ".GIT/config"));
        assertEquals(HttpStatus.NOT_FOUND, statusOf(ownerContext, "src/../.Git/config"));
        assertEquals(HttpStatus.NOT_FOUND, statusOf(ownerContext, ".git/../README.md"));
        assertTrue(workspacePathResolver.isHiddenEntryName(".GIT"));
    }

    /** Feature I2: installed packages (any depth) are never browsed or opened, by anyone. */
    @Test
    void nodeModulesIsHiddenEvenFromOwner() throws Exception {
        Files.createDirectories(workspaceRootPath.resolve("src/node_modules/express"));
        Files.writeString(workspaceRootPath.resolve("src/node_modules/express/index.js"), "module.exports = 1;");
        Files.createDirectories(workspaceRootPath.resolve("node_modules/left-pad"));
        Files.writeString(workspaceRootPath.resolve("node_modules/left-pad/index.js"), "x");
        WorkspaceAccessContext ownerContext = contextFor(ProjectMemberRole.OWNER, null);
        WorkspaceAccessContext memberContext = contextFor(ProjectMemberRole.MEMBER, "src");

        assertEquals(HttpStatus.NOT_FOUND, statusOf(ownerContext, "node_modules"));
        assertEquals(HttpStatus.NOT_FOUND, statusOf(ownerContext, "node_modules/left-pad/index.js"));
        assertEquals(HttpStatus.NOT_FOUND, statusOf(memberContext, "src/node_modules/express/index.js"));
        assertEquals(HttpStatus.NOT_FOUND, statusOf(memberContext, "src/Node_Modules/express/index.js"));
        assertEquals(HttpStatus.NOT_FOUND, statusOf(memberContext, "src/node_modules/../App.java"));
        assertTrue(workspacePathResolver.isHiddenEntryName("node_modules"));
        assertTrue(workspacePathResolver.isHiddenEntryName("NODE_MODULES"));
        assertEquals("src/App.java", workspacePathResolver.requireReadablePath(memberContext, "src/App.java"),
                "normal files still open");
    }

    /** Feature C2: where the helper really ended through a link inside the workspace is checked again. */
    @Test
    void resolvedPathIntoAHiddenFolderIs404() {
        ResponseStatusException hidden = assertThrows(ResponseStatusException.class, () -> workspacePathResolver
                .requireReadableResolvedPath(contextFor(ProjectMemberRole.OWNER, null), "src/node_modules/x/index.js"));
        assertEquals(HttpStatus.NOT_FOUND, HttpStatus.valueOf(hidden.getStatusCode().value()));
    }

    @Test
    void ownerWithWholeProjectCanOpenAnything() {
        WorkspaceAccessContext ownerContext = contextFor(ProjectMemberRole.OWNER, null);
        assertEquals("README.md", workspacePathResolver.requireReadablePath(ownerContext, "README.md"));
        assertEquals("", workspacePathResolver.requireReadablePath(ownerContext, ""));
    }

    @Test
    void symlinkInsideSharedFolderCannotReachOutside() {
        // "src/sneaky-link" -> README.md: the helper reports where it ended; that path is outside the share.
        ResponseStatusException outsideShare = assertThrows(ResponseStatusException.class, () -> workspacePathResolver
                .requireReadableResolvedPath(contextFor(ProjectMemberRole.MEMBER, "src"), "README.md"));
        assertEquals(HttpStatus.FORBIDDEN, HttpStatus.valueOf(outsideShare.getStatusCode().value()));
    }

    @Test
    void parentFoldersOfTheShareAreVisibleButSiblingsAreNot() {
        WorkspaceAccessContext deepShareContext = contextFor(ProjectMemberRole.MEMBER, "src/payments");
        assertTrue(workspacePathResolver.isVisibleToMember(deepShareContext, "src"));
        assertTrue(workspacePathResolver.isVisibleToMember(deepShareContext, "src/payments/Pay.java"));
        assertFalse(workspacePathResolver.isVisibleToMember(deepShareContext, "src/orders"));
        assertFalse(workspacePathResolver.isVisibleToMember(deepShareContext, "docs"));
    }
}