package com.securedev.backend.toolchain;

import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Feature I (M.5): repo files only PROPOSE versions (mise.toml wins over .tool-versions); nothing is confirmed. */
class ProjectToolchainProposalServiceImplTest {

    private static final Long SHARED_PROJECT_ID = 2L;

    private final RepositoryMirrorService repositoryMirrorService = mock(RepositoryMirrorService.class);
    private final ProjectToolchainService projectToolchainService = mock(ProjectToolchainService.class);
    private final ProjectToolchainProposalService projectToolchainProposalService =
            new ProjectToolchainProposalServiceImpl(repositoryMirrorService, new MiseToolsFileReaderImpl(),
                    projectToolchainService, mock(GithubAppInstallationTokenProvider.class));

    private void mirrorFile(String fileName, String content) {
        when(repositoryMirrorService.readRootFileAtBranch(SHARED_PROJECT_ID, "main", fileName,
                MiseToolsFileReader.MAX_FILE_BYTES)).thenReturn(Optional.ofNullable(content));
    }

    @Test
    void proposesFromTheFilesInPriorityOrder() {
        when(repositoryMirrorService.hasRepositoryMirror(SHARED_PROJECT_ID)).thenReturn(true);
        mirrorFile("mise.toml", "[tools]\nnode = \"22\"\n[tasks.x]\nrun = \"evil\"\n");
        mirrorFile(".mise.toml", null);
        mirrorFile(".tool-versions", "node 18\npnpm 9\npython 3.12\n");

        assertEquals(2, projectToolchainProposalService.proposeToolchainsFromMirror(SHARED_PROJECT_ID, "main"));

        verify(projectToolchainService).replaceProposedToolchains(SHARED_PROJECT_ID, Map.of("node", "22", "pnpm", "9"));
        verify(projectToolchainService, never()).updateProjectToolchains(any(), any(), any());
    }

    @Test
    void noMirrorMeansNoChangeAndABadFileChangesNothing() {
        when(repositoryMirrorService.hasRepositoryMirror(SHARED_PROJECT_ID)).thenReturn(false);
        assertEquals(-1, projectToolchainProposalService.proposeToolchainsFromMirror(SHARED_PROJECT_ID, "main"));
        verify(repositoryMirrorService, never()).readRootFileAtBranch(anyLong(), anyString(), anyString(), anyInt());

        when(repositoryMirrorService.hasRepositoryMirror(SHARED_PROJECT_ID)).thenReturn(true);
        when(repositoryMirrorService.readRootFileAtBranch(eq(SHARED_PROJECT_ID), eq("main"), eq("mise.toml"), anyInt()))
                .thenThrow(new IllegalStateException("File is larger than the limit"));
        assertEquals(-1, projectToolchainProposalService.proposeToolchainsFromMirror(SHARED_PROJECT_ID, "main"));
        verify(projectToolchainService, never()).replaceProposedToolchains(any(), any());
    }
}
