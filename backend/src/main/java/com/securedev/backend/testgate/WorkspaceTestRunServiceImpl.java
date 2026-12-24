package com.securedev.backend.testgate;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.config.TooManyRequestsException;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.testgate.dto.TestRunResponse;
import com.securedev.backend.testgate.dto.WorkspaceTestRunsResponse;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceChangeService;
import com.securedev.backend.workspace.WorkspaceGitLocks;
import com.securedev.backend.workspace.WorkspaceService;
import com.securedev.backend.workspace.WorkspaceStorageLocator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class WorkspaceTestRunServiceImpl implements WorkspaceTestRunService {

    static final String NO_TESTS_MESSAGE = "This project has no confirmed test commands yet (Project → Tests).";
    static final String ALREADY_RUNNING_MESSAGE = "Tests are already running in this workspace.";
    static final String COOLDOWN_MESSAGE = "Tests were started a moment ago. Please wait before starting them again.";
    static final String NOT_STARTED_MESSAGE = "Too many test runs are going on right now. Please try again shortly.";
    private static final Duration HOURLY_WINDOW = Duration.ofHours(1);
    private static final int LISTED_RUNS = 10;

    private final WorkspaceService workspaceService;
    private final WorkspaceChangeService workspaceChangeService;
    private final WorkspaceGitService workspaceGitService;
    private final WorkspaceStorageLocator workspaceStorageLocator;
    private final WorkspaceGitLocks workspaceGitLocks;
    private final WorkspaceContainerService workspaceContainerService;
    private final ProjectTestService projectTestService;
    private final WorkspaceTestRunRepository workspaceTestRunRepository;
    private final WorkspaceTestRunner workspaceTestRunner;
    private final TestGate testGate;
    private final TestGateProperties testGateProperties;
    private final PermissionService permissionService;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final Clock clock;
    /** Accepted starts per workspace (in memory, per server instance, like the other limits). */
    private final Map<String, Deque<Instant>> acceptedStartsByWorkspace = new ConcurrentHashMap<>();

    @Autowired
    public WorkspaceTestRunServiceImpl(WorkspaceService workspaceService, WorkspaceChangeService workspaceChangeService,
                                       WorkspaceGitService workspaceGitService,
                                       WorkspaceStorageLocator workspaceStorageLocator, WorkspaceGitLocks workspaceGitLocks,
                                       WorkspaceContainerService workspaceContainerService,
                                       ProjectTestService projectTestService,
                                       WorkspaceTestRunRepository workspaceTestRunRepository,
                                       WorkspaceTestRunner workspaceTestRunner, TestGate testGate,
                                       TestGateProperties testGateProperties, PermissionService permissionService,
                                       AuditService auditService, CompanyContext companyContext) {
        this(workspaceService, workspaceChangeService, workspaceGitService, workspaceStorageLocator, workspaceGitLocks,
                workspaceContainerService, projectTestService, workspaceTestRunRepository, workspaceTestRunner, testGate,
                testGateProperties, permissionService, auditService, companyContext, Clock.systemUTC());
    }

    /** For tests: a controllable clock (the cooldown). */
    WorkspaceTestRunServiceImpl(WorkspaceService workspaceService, WorkspaceChangeService workspaceChangeService,
                                WorkspaceGitService workspaceGitService, WorkspaceStorageLocator workspaceStorageLocator,
                                WorkspaceGitLocks workspaceGitLocks, WorkspaceContainerService workspaceContainerService,
                                ProjectTestService projectTestService, WorkspaceTestRunRepository workspaceTestRunRepository,
                                WorkspaceTestRunner workspaceTestRunner, TestGate testGate,
                                TestGateProperties testGateProperties, PermissionService permissionService,
                                AuditService auditService, CompanyContext companyContext, Clock clock) {
        this.workspaceService = workspaceService;
        this.workspaceChangeService = workspaceChangeService;
        this.workspaceGitService = workspaceGitService;
        this.workspaceStorageLocator = workspaceStorageLocator;
        this.workspaceGitLocks = workspaceGitLocks;
        this.workspaceContainerService = workspaceContainerService;
        this.projectTestService = projectTestService;
        this.workspaceTestRunRepository = workspaceTestRunRepository;
        this.workspaceTestRunner = workspaceTestRunner;
        this.testGate = testGate;
        this.testGateProperties = testGateProperties;
        this.permissionService = permissionService;
        this.auditService = auditService;
        this.companyContext = companyContext;
        this.clock = clock;
    }

    @Override
    public TestRunResponse startTestRun(Long actingUserAccountId, String workspaceId) {
        WorkspaceAccessContext access = workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        access.projectAccessGrant().requireCodeWrite(); // Feature O3
        Long sharedProjectId = access.projectAccessGrant().sharedProjectId();
        ConfirmedTestDefinition confirmed = projectTestService.findConfirmedTestDefinition(sharedProjectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, NO_TESTS_MESSAGE));
        Deque<Instant> acceptedStarts = acceptedStartsByWorkspace.computeIfAbsent(workspaceId, ignored -> new ArrayDeque<>());
        synchronized (acceptedStarts) {
            if (latestRun(workspaceId).filter(run -> run.getRunState() == TestRunState.RUNNING).isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, ALREADY_RUNNING_MESSAGE);
            }
            Instant now = clock.instant();
            requireOutsideCooldown(acceptedStarts, now);
            // Like a terminal open: the container and its services run (a stopped workspace is started).
            RunningWorkspaceContainer container = workspaceContainerService.ensureWorkspaceContainerRunning(
                    actingUserAccountId, workspaceId);
            Head head = headOf(actingUserAccountId, access);
            WorkspaceTestRun testRun = workspaceTestRunRepository.save(new WorkspaceTestRun(companyContext.requireCompanyId(),
                    workspaceId, sharedProjectId, actingUserAccountId, head.commitSha(), head.clean(), confirmed.version(),
                    confirmed.definition().commands().size(), now));
            acceptedStarts.addLast(now);
            auditService.recordAuditEvent(AuditEventType.TEST_RUN_STARTED, actingUserAccountId, sharedProjectId,
                    workspaceId + ": " + TestGateImpl.shortSha(head.commitSha()) + ", "
                            + confirmed.definition().commands().size() + " commands" + (head.clean() ? "" : ", uncommitted changes"));
            removeOldRuns(workspaceId);
            if (!workspaceTestRunner.startInBackground(testRun.getWorkspaceTestRunId(), container.containerId(),
                    confirmed.definition())) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, NOT_STARTED_MESSAGE);
            }
            return viewOf(testRun, false);
        }
    }

    @Override
    public WorkspaceTestRunsResponse listTestRuns(Long actingUserAccountId, String workspaceId) {
        WorkspaceAccessContext access = workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        Long sharedProjectId = access.projectAccessGrant().sharedProjectId();
        boolean testsDefined = projectTestService.findConfirmedTestDefinition(sharedProjectId).isPresent();
        Head head = headOf(actingUserAccountId, access);
        TestGateCheck check = testGate.check(workspaceId, sharedProjectId, head.commitSha());
        WorkspaceTestRunsResponse.GateResponse gate = new WorkspaceTestRunsResponse.GateResponse(check.mode().name(),
                head.branchName(), head.commitSha(), head.clean(), check.verdict().name(), check.blocked(), check.warned(),
                check.message(), permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId,
                        Permission.PROJECT_TESTS_BYPASS));
        List<TestRunResponse> runs = workspaceTestRunRepository
                .findByCompanyIdAndWorkspaceIdOrderByWorkspaceTestRunIdDesc(companyContext.requireCompanyId(), workspaceId)
                .stream().limit(LISTED_RUNS).map(run -> viewOf(run, false)).toList();
        return new WorkspaceTestRunsResponse(workspaceId, testsDefined, gate, runs);
    }

    @Override
    public TestRunResponse getTestRun(Long actingUserAccountId, String workspaceId, Long workspaceTestRunId) {
        workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        return workspaceTestRunRepository.findByCompanyIdAndWorkspaceTestRunId(companyContext.requireCompanyId(), workspaceTestRunId)
                .filter(run -> run.getWorkspaceId().equals(workspaceId))
                .map(run -> viewOf(run, true))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Test run not found"));
    }

    @Override
    public Optional<TestRunState> latestRunState(String workspaceId) {
        return latestRun(workspaceId).map(WorkspaceTestRun::getRunState);
    }

    // ---------- helpers ----------

    /** The current branch, its tip and whether the work tree (the member's scope) has uncommitted changes. */
    private Head headOf(Long actingUserAccountId, WorkspaceAccessContext access) {
        WorkspaceGitLocation location = workspaceStorageLocator.gitLocationOf(access.workspaceId(),
                access.workspaceDirectoryPath());
        String[] branchAndSha;
        try {
            branchAndSha = workspaceGitLocks.withWorkspaceGitLock(access.workspaceId(), () -> {
                String branchName = workspaceGitService.getCurrentBranchName(location);
                return new String[] {branchName, workspaceGitService.getBranchHeadSha(location, branchName)};
            });
        } catch (IllegalStateException | IllegalArgumentException gitFailure) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Could not read the workspace's current commit");
        }
        boolean clean = workspaceChangeService.listChangedFiles(actingUserAccountId, access.workspaceId()).isEmpty();
        return new Head(branchAndSha[0], branchAndSha[1], clean);
    }

    private record Head(String branchName, String commitSha, boolean clean) {
    }

    private Optional<WorkspaceTestRun> latestRun(String workspaceId) {
        return workspaceTestRunRepository.findFirstByCompanyIdAndWorkspaceIdOrderByWorkspaceTestRunIdDesc(
                companyContext.requireCompanyId(), workspaceId);
    }

    private void removeOldRuns(String workspaceId) {
        workspaceTestRunRepository.findByCompanyIdAndWorkspaceIdOrderByWorkspaceTestRunIdDesc(companyContext.requireCompanyId(), workspaceId)
                .stream().skip(testGateProperties.keptRuns())
                .filter(run -> run.getRunState() != TestRunState.RUNNING)
                .forEach(workspaceTestRunRepository::delete);
    }

    private void requireOutsideCooldown(Deque<Instant> acceptedStarts, Instant now) {
        while (!acceptedStarts.isEmpty() && !acceptedStarts.peekFirst().isAfter(now.minus(HOURLY_WINDOW))) {
            acceptedStarts.removeFirst();
        }
        if (!acceptedStarts.isEmpty() && now.isBefore(acceptedStarts.peekLast().plus(testGateProperties.minInterval()))) {
            throw new TooManyRequestsException(COOLDOWN_MESSAGE,
                    Duration.between(now, acceptedStarts.peekLast().plus(testGateProperties.minInterval())));
        }
        if (acceptedStarts.size() >= testGateProperties.maxPerHour()) {
            throw new TooManyRequestsException(COOLDOWN_MESSAGE,
                    Duration.between(now, acceptedStarts.peekFirst().plus(HOURLY_WINDOW)));
        }
    }

    private static TestRunResponse viewOf(WorkspaceTestRun run, boolean withLog) {
        return new TestRunResponse(run.getWorkspaceTestRunId(), run.getCommitSha(), run.isCleanWorkTree(),
                run.getRunState().name(), run.getCommandCount(), run.getFailedCommandNumber(), run.getExitCode(),
                run.getFailureReason() == null ? null : run.getFailureReason().name(), run.getMissingTool(),
                run.getStartedAt(), run.getFinishedAt(), run.duration().toSeconds(), withLog ? run.getTestLog() : null,
                run.isLogTruncated());
    }
}
