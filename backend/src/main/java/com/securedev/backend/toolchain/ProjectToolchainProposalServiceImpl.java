package com.securedev.backend.toolchain;

import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectConnectedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Service
public class ProjectToolchainProposalServiceImpl implements ProjectToolchainProposalService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProjectToolchainProposalServiceImpl.class);

    private final RepositoryMirrorService repositoryMirrorService;
    private final MiseToolsFileReader miseToolsFileReader;
    private final ProjectToolchainService projectToolchainService;
    private final GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    public ProjectToolchainProposalServiceImpl(RepositoryMirrorService repositoryMirrorService,
                                               MiseToolsFileReader miseToolsFileReader,
                                               ProjectToolchainService projectToolchainService,
                                               GithubAppInstallationTokenProvider githubAppInstallationTokenProvider) {
        this.repositoryMirrorService = repositoryMirrorService;
        this.miseToolsFileReader = miseToolsFileReader;
        this.projectToolchainService = projectToolchainService;
        this.githubAppInstallationTokenProvider = githubAppInstallationTokenProvider;
    }

    @Override
    public void proposeToolchainsForConnectedProject(SharedProjectConnectedEvent sharedProjectConnectedEvent) {
        Long sharedProjectId = sharedProjectConnectedEvent.sharedProjectId();
        try {
            String repositoryAccessToken = githubAppInstallationTokenProvider.getRepositoryAccessToken(
                    sharedProjectConnectedEvent.githubAppInstallationId(), sharedProjectConnectedEvent.githubRepoName());
            repositoryMirrorService.ensureFreshRepositoryMirror(sharedProjectId,
                    sharedProjectConnectedEvent.githubRepoFullName(), repositoryAccessToken);
        } catch (RuntimeException mirrorFailure) {
            LOGGER.warn("Project {}: mirror not ready for toolchain proposals ({})", sharedProjectId,
                    mirrorFailure.getClass().getSimpleName());
            return;
        }
        proposeToolchainsFromMirror(sharedProjectId, sharedProjectConnectedEvent.defaultBranchName());
    }

    @Override
    public int proposeToolchainsFromMirror(Long sharedProjectId, String defaultBranchName) {
        if (!repositoryMirrorService.hasRepositoryMirror(sharedProjectId)) {
            return -1;
        }
        try {
            Map<String, String> proposedRequestedVersions = new LinkedHashMap<>();
            // Priority order: a tool found in an earlier file wins.
            for (String toolFileName : MiseToolsFileReader.SUPPORTED_FILE_NAMES) {
                Optional<String> toolFileContent = repositoryMirrorService.readRootFileAtBranch(
                        sharedProjectId, defaultBranchName, toolFileName, MiseToolsFileReader.MAX_FILE_BYTES);
                if (toolFileContent.isEmpty()) {
                    continue;
                }
                MiseToolsFile miseToolsFile = miseToolsFileReader.readMiseToolsFile(toolFileName, toolFileContent.get());
                miseToolsFile.requestedVersions().forEach(proposedRequestedVersions::putIfAbsent);
                if (!miseToolsFile.rejectedEntries().isEmpty()) {
                    LOGGER.info("Project {}: {} entries skipped in {}", sharedProjectId,
                            miseToolsFile.rejectedEntries().size(), toolFileName);
                }
            }
            // T-G1: a Java project's JDK (and Maven) from its build files, unless a mise file named them.
            Map<String, String> javaBuildFiles = new LinkedHashMap<>();
            for (String buildFileName : JavaBuildFiles.FILE_NAMES) {
                try {
                    repositoryMirrorService.readRootFileAtBranch(sharedProjectId, defaultBranchName, buildFileName,
                            MiseToolsFileReader.MAX_FILE_BYTES).ifPresent(content -> javaBuildFiles.put(buildFileName, content));
                } catch (IllegalStateException tooBigOrUnreadable) {
                    // A large pom.xml is skipped: it never cancels the other proposals.
                }
            }
            JavaBuildFiles.propose(javaBuildFiles).forEach(proposedRequestedVersions::putIfAbsent);
            projectToolchainService.replaceProposedToolchains(sharedProjectId, proposedRequestedVersions);
            LOGGER.info("Project {}: {} toolchain version(s) proposed from the repo", sharedProjectId,
                    proposedRequestedVersions.size());
            return proposedRequestedVersions.size();
        } catch (MiseToolsFileRejectedException | IllegalArgumentException | IllegalStateException readFailure) {
            // Messages here are fixed texts; git messages are already redacted, but only the class is logged.
            LOGGER.warn("Project {}: toolchain files not read ({})", sharedProjectId, readFailure.getClass().getSimpleName());
            return -1;
        }
    }
}
