package com.securedev.backend.project;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SharedFolderPathNormalizationTest {

    @Test
    void cleansSlashesAndBackslashes() {
        assertEquals("src", ProjectMemberServiceImpl.normalizeSharedFolderPath("/src/"));
        assertEquals("src/payments", ProjectMemberServiceImpl.normalizeSharedFolderPath("/src//payments/"));
        assertEquals("src/payments", ProjectMemberServiceImpl.normalizeSharedFolderPath("src\\payments"));
        assertEquals("src", ProjectMemberServiceImpl.normalizeSharedFolderPath("  src  "));
    }

    @Test
    void blankOrRootMeansWholeProject() {
        assertNull(ProjectMemberServiceImpl.normalizeSharedFolderPath(null));
        assertNull(ProjectMemberServiceImpl.normalizeSharedFolderPath(""));
        assertNull(ProjectMemberServiceImpl.normalizeSharedFolderPath("   "));
        assertNull(ProjectMemberServiceImpl.normalizeSharedFolderPath("/"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../etc", "src/../secret", "./src", ".git", "src/.GIT/config", "src\u0000x"})
    void rejectsPathsThatEscapeOrTouchGit(String dangerousPath) {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> ProjectMemberServiceImpl.normalizeSharedFolderPath(dangerousPath));
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
    }

    @Test
    void rejectsPathsThatAreTooLong() {
        String tooLongPath = "a".repeat(501);
        assertThrows(ResponseStatusException.class,
                () -> ProjectMemberServiceImpl.normalizeSharedFolderPath(tooLongPath));
    }
}