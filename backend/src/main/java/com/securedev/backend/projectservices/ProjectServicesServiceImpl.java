package com.securedev.backend.projectservices;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.projectservices.dto.ComposeImportResponse;
import com.securedev.backend.projectservices.dto.ProjectServicesResponse;
import com.securedev.backend.projectservices.dto.ServicesDefinitionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

@Service
public class ProjectServicesServiceImpl implements ProjectServicesService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProjectServicesServiceImpl.class);
    private static final int MAX_PROBLEMS_SHOWN = 20;

    private final ProjectAccessPolicy projectAccessPolicy;
    private final ProjectServiceDefinitionRepository projectServiceDefinitionRepository;
    private final ProjectServicesFileReader projectServicesFileReader;
    private final ComposeImportReader composeImportReader;
    private final ProjectServicesProperties projectServicesProperties;
    private final RepositoryMirrorService repositoryMirrorService;
    private final SharedProjectRepository sharedProjectRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final CompanyContext companyContext;
    private final PermissionService permissionService;
    private final Clock clock = Clock.systemUTC();

    public ProjectServicesServiceImpl(ProjectAccessPolicy projectAccessPolicy,
                                      ProjectServiceDefinitionRepository projectServiceDefinitionRepository,
                                      ProjectServicesFileReader projectServicesFileReader,
                                      ComposeImportReader composeImportReader,
                                      ProjectServicesProperties projectServicesProperties,
                                      RepositoryMirrorService repositoryMirrorService,
                                      SharedProjectRepository sharedProjectRepository,
                                      AuditService auditService,
                                      ObjectMapper objectMapper,
                                      ApplicationEventPublisher applicationEventPublisher,
                                      CompanyContext companyContext,
                                      PermissionService permissionService) {
        this.permissionService = permissionService;
        this.companyContext = companyContext;
        this.projectAccessPolicy = projectAccessPolicy;
        this.projectServiceDefinitionRepository = projectServiceDefinitionRepository;
        this.projectServicesFileReader = projectServicesFileReader;
        this.composeImportReader = composeImportReader;
        this.projectServicesProperties = projectServicesProperties;
        this.repositoryMirrorService = repositoryMirrorService;
        this.sharedProjectRepository = sharedProjectRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectServicesResponse getProjectServices(Long actingUserAccountId, Long sharedProjectId) {
        projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
        return responseFor(sharedProjectId, permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId,
                Permission.PROJECT_SERVICES_CONFIRM));
    }

    @Override
    @Transactional
    public ProjectServicesResponse confirmProjectServices(Long actingUserAccountId, Long sharedProjectId,
                                                          Map<String, Object> rawDefinition) {
        requirePermitted(actingUserAccountId, sharedProjectId, "Your role does not allow you to confirm project services");
        ProjectServicesDefinition definition;
        try {
            definition = projectServicesFileReader.readServicesDefinition(rawDefinition);
        } catch (ProjectServicesFileRejectedException refused) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, refusalMessage(refused.getProblems()));
        }
        String definitionJson = toJson(definition);
        ProjectServiceDefinition confirmedRow = projectServiceDefinitionRepository
                .findByCompanyIdAndSharedProjectIdAndDefinitionState(companyContext.requireCompanyId(), sharedProjectId, ProjectServicesState.CONFIRMED)
                .orElseGet(() -> new ProjectServiceDefinition(companyContext.requireCompanyId(), sharedProjectId, ProjectServicesState.CONFIRMED));
        confirmedRow.confirm(ProjectServicesSource.OWNER, definitionJson, actingUserAccountId, clock.instant());
        projectServiceDefinitionRepository.save(confirmedRow);
        // A proposal that is now confirmed as is has nothing left to confirm.
        projectServiceDefinitionRepository.findByCompanyIdAndSharedProjectIdAndDefinitionState(companyContext.requireCompanyId(), sharedProjectId, ProjectServicesState.PROPOSED)
                .filter(proposedRow -> proposedRow.getProblemsText() == null && definitionJson.equals(proposedRow.getDefinitionJson()))
                .ifPresent(projectServiceDefinitionRepository::delete);
        auditService.recordAuditEvent(AuditEventType.PROJECT_SERVICES_CHANGED, actingUserAccountId, sharedProjectId,
                "v" + confirmedRow.getDefinitionVersion() + " confirmed: " + definition.describeCounts());
        applicationEventPublisher.publishEvent(new ProjectServicesConfirmedEvent(sharedProjectId,
                confirmedRow.getDefinitionVersion(), definition.services().stream()
                        .map(ProjectServicesDefinition.ProjectServiceEntry::image).distinct().toList()));
        return responseFor(sharedProjectId, true);
    }

    @Override
    @Transactional(readOnly = true)
    public ComposeImportResponse importComposeFile(Long actingUserAccountId, Long sharedProjectId) {
        requirePermitted(actingUserAccountId, sharedProjectId, "Your role does not allow you to import a compose file");
        SharedProject sharedProject = sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        if (!repositoryMirrorService.hasRepositoryMirror(sharedProjectId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The repository is not available yet; try again shortly");
        }
        for (String composeFileName : ComposeImportReader.COMPOSE_FILE_NAMES) {
            Optional<String> composeFile;
            try {
                composeFile = repositoryMirrorService.readRootFileAtBranch(sharedProjectId,
                        sharedProject.getDefaultBranchName(), composeFileName, ProjectServicesFileReader.MAX_FILE_BYTES);
            } catch (IllegalStateException tooBigOrUnreadable) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, composeFileName + " is too big or unreadable");
            }
            if (composeFile.isPresent()) {
                try {
                    ComposeImportReader.ComposeImport composeImport = composeImportReader.readComposeFile(composeFile.get());
                    return new ComposeImportResponse(composeFileName, viewOf(composeImport.proposal(), null, true),
                            composeImport.leftOut());
                } catch (ProjectServicesFileRejectedException refused) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, refusalMessage(refused.getProblems()));
                }
            }
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No compose file on the default branch");
    }

    @Override
    @Transactional
    public boolean recordRepositoryProposal(Long sharedProjectId, ProjectServicesDefinition proposedDefinition,
                                            List<String> problems) {
        String proposedJson = toJson(proposedDefinition == null ? ProjectServicesDefinition.empty() : proposedDefinition);
        String problemsText = problems == null || problems.isEmpty() ? null : String.join("\n", problems);
        Optional<ProjectServiceDefinition> confirmedRow = projectServiceDefinitionRepository
                .findByCompanyIdAndSharedProjectIdAndDefinitionState(companyContext.requireCompanyId(), sharedProjectId, ProjectServicesState.CONFIRMED);
        Optional<ProjectServiceDefinition> proposedRow = projectServiceDefinitionRepository
                .findByCompanyIdAndSharedProjectIdAndDefinitionState(companyContext.requireCompanyId(), sharedProjectId, ProjectServicesState.PROPOSED);
        if (problemsText == null && confirmedRow.isPresent() && proposedJson.equals(confirmedRow.get().getDefinitionJson())) {
            proposedRow.ifPresent(projectServiceDefinitionRepository::delete);
            return proposedRow.isPresent();
        }
        if (proposedRow.isPresent() && proposedJson.equals(proposedRow.get().getDefinitionJson())
                && java.util.Objects.equals(problemsText, proposedRow.get().getProblemsText())) {
            return false;
        }
        ProjectServiceDefinition row = proposedRow
                .orElseGet(() -> new ProjectServiceDefinition(companyContext.requireCompanyId(), sharedProjectId, ProjectServicesState.PROPOSED));
        row.replaceProposal(ProjectServicesSource.REPOSITORY, proposedJson, problemsText, clock.instant());
        projectServiceDefinitionRepository.save(row);
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ConfirmedProjectServices> findConfirmedProjectServices(Long sharedProjectId) {
        return projectServiceDefinitionRepository
                .findByCompanyIdAndSharedProjectIdAndDefinitionState(companyContext.requireCompanyId(), sharedProjectId, ProjectServicesState.CONFIRMED)
                .map(row -> new ConfirmedProjectServices(sharedProjectId, row.getDefinitionVersion(),
                        fromJson(row.getDefinitionJson())));
    }

    // ---------- views ----------

    private ProjectServicesResponse responseFor(Long sharedProjectId, boolean ownerView) {
        ServicesDefinitionResponse confirmed = projectServiceDefinitionRepository
                .findByCompanyIdAndSharedProjectIdAndDefinitionState(companyContext.requireCompanyId(), sharedProjectId, ProjectServicesState.CONFIRMED)
                .map(row -> viewOf(fromJson(row.getDefinitionJson()), row, ownerView))
                .orElse(null);
        ServicesDefinitionResponse proposed = ownerView
                ? projectServiceDefinitionRepository
                        .findByCompanyIdAndSharedProjectIdAndDefinitionState(companyContext.requireCompanyId(), sharedProjectId, ProjectServicesState.PROPOSED)
                        .map(row -> viewOf(fromJson(row.getDefinitionJson()), row, true))
                        .orElse(null)
                : null;
        return new ProjectServicesResponse(sharedProjectId, confirmed, proposed,
                List.copyOf(new TreeSet<>(projectServicesProperties.approvedImages().keySet())));
    }

    /** ownerView=false: names only, never values, setup or run commands. */
    private ServicesDefinitionResponse viewOf(ProjectServicesDefinition definition, ProjectServiceDefinition row,
                                              boolean ownerView) {
        List<ServicesDefinitionResponse.ServiceResponse> services = new ArrayList<>();
        for (ProjectServicesDefinition.ProjectServiceEntry service : definition.services()) {
            ProjectServicesProperties.ApprovedServiceImage approvedImage =
                    projectServicesProperties.approvedImages().get(service.image());
            services.add(new ServicesDefinitionResponse.ServiceResponse(service.image(), service.alias(),
                    approvedImage == null ? null : approvedImage.port(), List.copyOf(service.env().keySet()),
                    ownerView ? service.env() : null, ownerView ? service.init() : null));
        }
        Map<String, ServicesDefinitionResponse.RunCommandResponse> run = null;
        if (ownerView) {
            run = new LinkedHashMap<>();
            for (Map.Entry<String, ProjectServicesDefinition.ProjectRunCommand> runCommand : definition.run().entrySet()) {
                run.put(runCommand.getKey(), new ServicesDefinitionResponse.RunCommandResponse(
                        runCommand.getValue().command(), runCommand.getValue().port()));
            }
        }
        List<String> problems = row == null || row.getProblemsText() == null
                ? null : List.of(row.getProblemsText().split("\n"));
        return new ServicesDefinitionResponse(
                row == null || row.getDefinitionState() != ProjectServicesState.CONFIRMED ? null : row.getDefinitionVersion(),
                row == null ? null : row.getDefinitionSource().name(),
                row == null ? null : row.getConfirmedAt(),
                row == null ? null : row.getUpdatedAt(),
                services, List.copyOf(definition.env().keySet()),
                ownerView ? definition.env() : null,
                ownerView ? definition.setup() : null,
                run, problems);
    }

    // ---------- helpers ----------

    private void requirePermitted(Long actingUserAccountId, Long sharedProjectId, String forbiddenMessage) {
        projectAccessPolicy.requireProjectAccess(actingUserAccountId, sharedProjectId);
        if (!permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId,
                Permission.PROJECT_SERVICES_CONFIRM)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbiddenMessage);
        }
    }

    /** Key names and positions only: safe to return. */
    static String refusalMessage(List<String> problems) {
        List<String> shownProblems = problems.size() > MAX_PROBLEMS_SHOWN ? problems.subList(0, MAX_PROBLEMS_SHOWN) : problems;
        return "Services definition refused: " + String.join("; ", shownProblems)
                + (problems.size() > MAX_PROBLEMS_SHOWN ? "; …" : "");
    }

    private String toJson(ProjectServicesDefinition definition) {
        try {
            return objectMapper.writeValueAsString(definition);
        } catch (JacksonException serializationFailure) {
            throw new IllegalStateException("Services definition could not be stored");
        }
    }

    private ProjectServicesDefinition fromJson(String definitionJson) {
        try {
            return objectMapper.readValue(definitionJson, ProjectServicesDefinition.class);
        } catch (JacksonException unreadable) {
            LOGGER.error("A stored services definition could not be read ({})", unreadable.getClass().getSimpleName());
            return ProjectServicesDefinition.empty();
        }
    }
}
