package com.securedev.backend.projectservices;

import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectConnectedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
public class ProjectServicesProposalServiceImpl implements ProjectServicesProposalService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProjectServicesProposalServiceImpl.class);

    private final RepositoryMirrorService repositoryMirrorService;
    private final ProjectServicesFileReader projectServicesFileReader;
    private final ProjectServicesService projectServicesService;
    private final GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    public ProjectServicesProposalServiceImpl(RepositoryMirrorService repositoryMirrorService,
                                              ProjectServicesFileReader projectServicesFileReader,
                                              ProjectServicesService projectServicesService,
                                              GithubAppInstallationTokenProvider githubAppInstallationTokenProvider) {
        this.repositoryMirrorService = repositoryMirrorService;
        this.projectServicesFileReader = projectServicesFileReader;
        this.projectServicesService = projectServicesService;
        this.githubAppInstallationTokenProvider = githubAppInstallationTokenProvider;
    }

    @Override
    public int proposeServicesFromMirror(Long sharedProjectId, String defaultBranchName) {
        if (!repositoryMirrorService.hasRepositoryMirror(sharedProjectId)) {
            return -1;
        }
        Optional<String> servicesFile;
        try {
            servicesFile = repositoryMirrorService.readFileAtBranch(sharedProjectId, defaultBranchName,
                    ProjectServicesFileReader.SERVICES_FILE_PATH, ProjectServicesFileReader.MAX_FILE_BYTES);
        } catch (IllegalArgumentException | IllegalStateException unreadable) {
            // Too big, or git failed: recorded as a problem the owner sees (no content, no path).
            boolean changed = projectServicesService.recordRepositoryProposal(sharedProjectId, null,
                    List.of(ProjectServicesFileReader.SERVICES_FILE_PATH + " is larger than 64 KB or unreadable"));
            LOGGER.warn("Project {}: services file not read ({})", sharedProjectId, unreadable.getClass().getSimpleName());
            return changed ? 1 : 0;
        }
        if (servicesFile.isEmpty()) {
            return 0;
        }
        boolean changed;
        try {
            ProjectServicesDefinition proposedDefinition = projectServicesFileReader.readServicesFile(servicesFile.get());
            changed = projectServicesService.recordRepositoryProposal(sharedProjectId, proposedDefinition, List.of());
            LOGGER.info("Project {}: services file read ({}){}", sharedProjectId, proposedDefinition.describeCounts(),
                    changed ? ", proposed to the owner" : ", unchanged");
        } catch (ProjectServicesFileRejectedException refused) {
            changed = projectServicesService.recordRepositoryProposal(sharedProjectId, null, refused.getProblems());
            LOGGER.info("Project {}: services file refused ({} problem(s))", sharedProjectId, refused.getProblems().size());
        }
        return changed ? 1 : 0;
    }

    @Override
    public void proposeServicesForConnectedProject(SharedProjectConnectedEvent sharedProjectConnectedEvent) {
        Long sharedProjectId = sharedProjectConnectedEvent.sharedProjectId();
        try {
            String repositoryAccessToken = githubAppInstallationTokenProvider.getRepositoryAccessToken(
                    sharedProjectConnectedEvent.githubAppInstallationId(), sharedProjectConnectedEvent.githubRepoName());
            repositoryMirrorService.ensureFreshRepositoryMirror(sharedProjectId,
                    sharedProjectConnectedEvent.githubRepoFullName(), repositoryAccessToken);
        } catch (RuntimeException mirrorFailure) {
            LOGGER.warn("Project {}: mirror not ready for a services proposal ({})", sharedProjectId,
                    mirrorFailure.getClass().getSimpleName());
            return;
        }
        proposeServicesFromMirror(sharedProjectId, sharedProjectConnectedEvent.defaultBranchName());
    }
}
