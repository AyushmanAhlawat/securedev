package com.securedev.backend.testgate;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.testgate.dto.ProjectTestsResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
public class ProjectTestServiceImpl implements ProjectTestService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProjectTestServiceImpl.class);
    private static final int MAX_PROBLEMS_SHOWN = 20;
    static final String FORBIDDEN_MESSAGE = "Your role does not allow changing the project's tests";

    private final ProjectTestDefinitionRepository projectTestDefinitionRepository;
    private final ProjectTestSettingsRepository projectTestSettingsRepository;
    private final TestDefinitionReader testDefinitionReader;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final PermissionService permissionService;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final ObjectMapper objectMapper;
    private final Clock clock = Clock.systemUTC();

    public ProjectTestServiceImpl(ProjectTestDefinitionRepository projectTestDefinitionRepository,
                                  ProjectTestSettingsRepository projectTestSettingsRepository,
                                  TestDefinitionReader testDefinitionReader, ProjectAccessPolicy projectAccessPolicy,
                                  PermissionService permissionService, AuditService auditService,
                                  CompanyContext companyContext, ObjectMapper objectMapper) {
        this.projectTestDefinitionRepository = projectTestDefinitionRepository;
        this.projectTestSettingsRepository = projectTestSettingsRepository;
        this.testDefinitionReader = testDefinitionReader;
        this.projectAccessPolicy = projectAccessPolicy;
        this.permissionService = permissionService;
        this.auditService = auditService;
        this.companyContext = companyContext;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectTestsResponse getProjectTests(Long actingUserAccountId, Long sharedProjectId) {
        projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
        return responseFor(actingUserAccountId, sharedProjectId);
    }

    @Override
    @Transactional
    public ProjectTestsResponse confirmTestDefinition(Long actingUserAccountId, Long sharedProjectId,
                                                      Map<String, Object> rawDefinition) {
        requireManage(actingUserAccountId, sharedProjectId);
        TestDefinition definition;
        try {
            definition = testDefinitionReader.readTestDefinition(rawDefinition);
        } catch (TestDefinitionRejectedException refused) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, refusalMessage(refused.getProblems()));
        }
        Long companyId = companyContext.requireCompanyId();
        ProjectTestDefinition confirmedRow = row(sharedProjectId, TestDefinitionState.CONFIRMED)
                .orElseGet(() -> new ProjectTestDefinition(companyId, sharedProjectId, TestDefinitionState.CONFIRMED));
        String commandsJson = toJson(definition.commands());
        confirmedRow.confirm(commandsJson, definition.workingFolder(), definition.timeoutSeconds(), actingUserAccountId,
                clock.instant());
        projectTestDefinitionRepository.save(confirmedRow);
        // A proposal confirmed as it is has nothing left to confirm.
        row(sharedProjectId, TestDefinitionState.PROPOSED)
                .filter(proposed -> proposed.getProblemsText() == null && sameDefinition(proposed, confirmedRow))
                .ifPresent(projectTestDefinitionRepository::delete);
        auditService.recordAuditEvent(AuditEventType.TEST_DEFINITION_CONFIRMED, actingUserAccountId, sharedProjectId,
                "v" + confirmedRow.getDefinitionVersion() + " confirmed: " + definition.commands().size()
                        + " commands, timeout " + definition.timeoutSeconds() + "s");
        return responseFor(actingUserAccountId, sharedProjectId);
    }

    @Override
    @Transactional
    public ProjectTestsResponse changeGateMode(Long actingUserAccountId, Long sharedProjectId, String gateMode) {
        requireManage(actingUserAccountId, sharedProjectId);
        TestGateMode newMode;
        try {
            newMode = TestGateMode.valueOf(gateMode == null ? "" : gateMode.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknownMode) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "mode: OFF, WARN or REQUIRED");
        }
        Long companyId = companyContext.requireCompanyId();
        ProjectTestSettings settings = projectTestSettingsRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId)
                .orElseGet(() -> new ProjectTestSettings(companyId, sharedProjectId));
        TestGateMode previousMode = settings.getGateMode() == null ? TestGateMode.REQUIRED : settings.getGateMode();
        settings.changeGateMode(newMode, actingUserAccountId, clock.instant());
        projectTestSettingsRepository.save(settings);
        if (previousMode != newMode) {
            auditService.recordAuditEvent(AuditEventType.TEST_GATE_MODE_CHANGED, actingUserAccountId, sharedProjectId,
                    previousMode + " -> " + newMode);
        }
        return responseFor(actingUserAccountId, sharedProjectId);
    }

    @Override
    @Transactional
    public void recordRepositoryProposal(Long sharedProjectId, TestDefinition proposedDefinition,
                                         TestDefinitionSource source, List<String> problems) {
        Long companyId = companyContext.requireCompanyId();
        String problemsText = problems == null || problems.isEmpty() ? null : String.join("\n", problems);
        Optional<ProjectTestDefinition> proposedRow = row(sharedProjectId, TestDefinitionState.PROPOSED);
        if (proposedDefinition == null && problemsText == null) {
            proposedRow.ifPresent(projectTestDefinitionRepository::delete);
            return;
        }
        TestDefinition definition = proposedDefinition == null
                ? new TestDefinition(List.of(), null, 0) : proposedDefinition;
        String commandsJson = toJson(definition.commands());
        Optional<ProjectTestDefinition> confirmedRow = row(sharedProjectId, TestDefinitionState.CONFIRMED);
        if (problemsText == null && confirmedRow.isPresent() && commandsJson.equals(confirmedRow.get().getCommandsJson())
                && Objects.equals(definition.workingFolder(), confirmedRow.get().getWorkingFolder())
                && definition.timeoutSeconds() == confirmedRow.get().getTimeoutSeconds()) {
            proposedRow.ifPresent(projectTestDefinitionRepository::delete);
            return;
        }
        ProjectTestDefinition row = proposedRow
                .orElseGet(() -> new ProjectTestDefinition(companyId, sharedProjectId, TestDefinitionState.PROPOSED));
        row.replaceProposal(source, commandsJson, definition.workingFolder(), definition.timeoutSeconds(), problemsText,
                clock.instant());
        projectTestDefinitionRepository.save(row);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ConfirmedTestDefinition> findConfirmedTestDefinition(Long sharedProjectId) {
        return row(sharedProjectId, TestDefinitionState.CONFIRMED)
                .map(row -> new ConfirmedTestDefinition(row.getDefinitionVersion(), definitionOf(row)));
    }

    @Override
    @Transactional(readOnly = true)
    public TestGateMode effectiveGateMode(Long sharedProjectId) {
        if (row(sharedProjectId, TestDefinitionState.CONFIRMED).isEmpty()) {
            return TestGateMode.OFF;
        }
        return chosenMode(sharedProjectId).orElse(TestGateMode.REQUIRED);
    }

    // ---------- helpers ----------

    private ProjectTestsResponse responseFor(Long actingUserAccountId, Long sharedProjectId) {
        ProjectTestsResponse.TestDefinitionView confirmed = row(sharedProjectId, TestDefinitionState.CONFIRMED)
                .map(this::viewOf).orElse(null);
        ProjectTestsResponse.TestDefinitionView proposed = row(sharedProjectId, TestDefinitionState.PROPOSED)
                .map(this::viewOf).orElse(null);
        return new ProjectTestsResponse(sharedProjectId, confirmed, proposed, effectiveGateMode(sharedProjectId).name(),
                chosenMode(sharedProjectId).map(Enum::name).orElse(null),
                permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId, Permission.PROJECT_SETTINGS_MANAGE),
                permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId, Permission.PROJECT_TESTS_BYPASS));
    }

    private ProjectTestsResponse.TestDefinitionView viewOf(ProjectTestDefinition row) {
        boolean confirmed = row.getDefinitionState() == TestDefinitionState.CONFIRMED;
        return new ProjectTestsResponse.TestDefinitionView(definitionOf(row).commands(), row.getWorkingFolder(),
                row.getTimeoutSeconds() / 60, confirmed ? row.getDefinitionVersion() : null,
                row.getDefinitionSource().name(), row.getConfirmedAt(), row.getUpdatedAt(),
                row.getProblemsText() == null ? null : List.of(row.getProblemsText().split("\n")));
    }

    private Optional<TestGateMode> chosenMode(Long sharedProjectId) {
        return projectTestSettingsRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .map(ProjectTestSettings::getGateMode);
    }

    private Optional<ProjectTestDefinition> row(Long sharedProjectId, TestDefinitionState state) {
        return projectTestDefinitionRepository.findByCompanyIdAndSharedProjectIdAndDefinitionState(
                companyContext.requireCompanyId(), sharedProjectId, state);
    }

    private void requireManage(Long actingUserAccountId, Long sharedProjectId) {
        projectAccessPolicy.requireProjectAccess(actingUserAccountId, sharedProjectId);
        if (!permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId, Permission.PROJECT_SETTINGS_MANAGE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, FORBIDDEN_MESSAGE);
        }
    }

    private static boolean sameDefinition(ProjectTestDefinition first, ProjectTestDefinition second) {
        return first.getCommandsJson().equals(second.getCommandsJson())
                && Objects.equals(first.getWorkingFolder(), second.getWorkingFolder())
                && first.getTimeoutSeconds() == second.getTimeoutSeconds();
    }

    private TestDefinition definitionOf(ProjectTestDefinition row) {
        try {
            return new TestDefinition(objectMapper.readValue(row.getCommandsJson(), new TypeReference<List<String>>() { }),
                    row.getWorkingFolder(), row.getTimeoutSeconds());
        } catch (JacksonException unreadable) {
            LOGGER.error("A stored test definition could not be read ({})", unreadable.getClass().getSimpleName());
            return new TestDefinition(List.of(), row.getWorkingFolder(), row.getTimeoutSeconds());
        }
    }

    private String toJson(List<String> commands) {
        try {
            return objectMapper.writeValueAsString(commands);
        } catch (JacksonException serializationFailure) {
            throw new IllegalStateException("Test definition could not be stored");
        }
    }

    /** Key names and positions only: safe to return. */
    static String refusalMessage(List<String> problems) {
        List<String> shown = problems.size() > MAX_PROBLEMS_SHOWN ? problems.subList(0, MAX_PROBLEMS_SHOWN) : problems;
        return "Test definition refused: " + String.join("; ", shown) + (problems.size() > MAX_PROBLEMS_SHOWN ? "; …" : "");
    }
}
