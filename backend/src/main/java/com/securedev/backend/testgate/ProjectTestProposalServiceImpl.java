package com.securedev.backend.testgate;

import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.projectservices.ProjectServicesFileReader;
import com.securedev.backend.projectservices.ProjectServicesFileRejectedException;
import com.securedev.backend.projectservices.SafeYaml;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class ProjectTestProposalServiceImpl implements ProjectTestProposalService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProjectTestProposalServiceImpl.class);
    private static final String TEST_SECTION = "test";

    private final RepositoryMirrorService repositoryMirrorService;
    private final TestDefinitionReader testDefinitionReader;
    private final ProjectTestService projectTestService;

    public ProjectTestProposalServiceImpl(RepositoryMirrorService repositoryMirrorService,
                                          TestDefinitionReader testDefinitionReader,
                                          ProjectTestService projectTestService) {
        this.repositoryMirrorService = repositoryMirrorService;
        this.testDefinitionReader = testDefinitionReader;
        this.projectTestService = projectTestService;
    }

    @Override
    public boolean proposeTestsFromMirror(Long sharedProjectId, String defaultBranchName) {
        if (!repositoryMirrorService.hasRepositoryMirror(sharedProjectId)) {
            return false;
        }
        try {
            Optional<Object> testSection = testSectionOf(sharedProjectId, defaultBranchName);
            if (testSection.isPresent()) {
                try {
                    projectTestService.recordRepositoryProposal(sharedProjectId,
                            testDefinitionReader.readTestDefinition(testSection.get()), TestDefinitionSource.REPOSITORY, List.of());
                } catch (TestDefinitionRejectedException refused) {
                    projectTestService.recordRepositoryProposal(sharedProjectId, null, TestDefinitionSource.REPOSITORY,
                            refused.getProblems());
                }
                return true;
            }
            Map<String, String> buildFiles = new LinkedHashMap<>();
            for (String fileName : TestDefinitionReaderImpl.BUILD_FILE_NAMES) {
                repositoryMirrorService.readRootFileAtBranch(sharedProjectId, defaultBranchName, fileName,
                        ProjectServicesFileReader.MAX_FILE_BYTES).ifPresent(content -> buildFiles.put(fileName, content));
            }
            Optional<TestDefinition> detected = testDefinitionReader.detectFromBuildFiles(buildFiles);
            projectTestService.recordRepositoryProposal(sharedProjectId, detected.orElse(null),
                    TestDefinitionSource.DETECTED, List.of());
            return detected.isPresent();
        } catch (IllegalArgumentException | IllegalStateException unreadable) {
            // Too big, or git failed: nothing is proposed (only the class is logged).
            LOGGER.warn("Project {}: test proposal skipped ({})", sharedProjectId, unreadable.getClass().getSimpleName());
            return false;
        }
    }

    /** The services file's test section, if the file exists, is valid YAML and has one. */
    private Optional<Object> testSectionOf(Long sharedProjectId, String defaultBranchName) {
        Optional<String> servicesFile = repositoryMirrorService.readFileAtBranch(sharedProjectId, defaultBranchName,
                ProjectServicesFileReader.SERVICES_FILE_PATH, ProjectServicesFileReader.MAX_FILE_BYTES);
        if (servicesFile.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(SafeYaml.loadMapping(servicesFile.get(), ProjectServicesFileReader.MAX_FILE_BYTES)
                    .get(TEST_SECTION));
        } catch (ProjectServicesFileRejectedException unreadableYaml) {
            return Optional.empty(); // the services proposal shows the owner what is wrong with the file
        }
    }
}
