package com.securedev.backend.testgate;

import com.securedev.backend.git.RepositoryMirrorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Feature T: proposals from the default branch — the services file's test section first, else the build files. */
class ProjectTestProposalServiceImplTest {

    private static final Long PROJECT_ID = 4L;

    private final RepositoryMirrorService mirror = mock(RepositoryMirrorService.class);
    private final ProjectTestService projectTestService = mock(ProjectTestService.class);
    private final ProjectTestProposalServiceImpl proposals = new ProjectTestProposalServiceImpl(mirror,
            new TestDefinitionReaderImpl(new TestGateProperties(10, Duration.ofMinutes(10), Duration.ofMinutes(60),
                    262_144, Duration.ofSeconds(10), 60, 20), JsonMapper.builder().build()), projectTestService);

    @BeforeEach
    void aMirror() {
        when(mirror.hasRepositoryMirror(PROJECT_ID)).thenReturn(true);
        when(mirror.readFileAtBranch(eq(PROJECT_ID), eq("main"), anyString(), anyInt())).thenReturn(Optional.empty());
        when(mirror.readRootFileAtBranch(eq(PROJECT_ID), eq("main"), anyString(), anyInt())).thenReturn(Optional.empty());
    }

    @Test
    void theServicesFilesTestSectionWins() {
        when(mirror.readFileAtBranch(PROJECT_ID, "main", ".securedev/services.yaml", 65_536)).thenReturn(Optional.of(
                "services: []\ntest:\n  commands: [npm ci, npm test]\n  folder: web\n  timeoutMinutes: 5\n"));
        when(mirror.readRootFileAtBranch(PROJECT_ID, "main", "pom.xml", 65_536)).thenReturn(Optional.of("<project/>"));
        assertTrue(proposals.proposeTestsFromMirror(PROJECT_ID, "main"));
        verify(projectTestService).recordRepositoryProposal(PROJECT_ID,
                new TestDefinition(List.of("npm ci", "npm test"), "web", 300), TestDefinitionSource.REPOSITORY, List.of());
    }

    @Test
    void aRefusedSectionIsProposedWithItsProblems() {
        when(mirror.readFileAtBranch(PROJECT_ID, "main", ".securedev/services.yaml", 65_536)).thenReturn(Optional.of(
                "test:\n  commands: []\n  image: evil\n"));
        assertTrue(proposals.proposeTestsFromMirror(PROJECT_ID, "main"));
        verify(projectTestService).recordRepositoryProposal(eq(PROJECT_ID), isNull(), eq(TestDefinitionSource.REPOSITORY),
                argThat(problems -> problems.contains("test.image: unknown key")));
    }

    @Test
    void withoutATestSectionTheBuildFilesSuggestOneOrNothing() {
        when(mirror.readFileAtBranch(PROJECT_ID, "main", ".securedev/services.yaml", 65_536))
                .thenReturn(Optional.of("services: []\n"));
        when(mirror.readRootFileAtBranch(PROJECT_ID, "main", "Cargo.toml", 65_536)).thenReturn(Optional.of("[package]"));
        assertTrue(proposals.proposeTestsFromMirror(PROJECT_ID, "main"));
        verify(projectTestService).recordRepositoryProposal(PROJECT_ID, new TestDefinition(List.of("cargo test"), null, 600),
                TestDefinitionSource.DETECTED, List.of());

        when(mirror.readRootFileAtBranch(PROJECT_ID, "main", "Cargo.toml", 65_536)).thenReturn(Optional.empty());
        assertFalse(proposals.proposeTestsFromMirror(PROJECT_ID, "main"));
        verify(projectTestService).recordRepositoryProposal(PROJECT_ID, null, TestDefinitionSource.DETECTED, List.of());
    }

    @Test
    void noMirrorNoProposal() {
        when(mirror.hasRepositoryMirror(PROJECT_ID)).thenReturn(false);
        assertFalse(proposals.proposeTestsFromMirror(PROJECT_ID, "main"));
        verify(projectTestService, never()).recordRepositoryProposal(any(), any(), any(), any());
    }
}
