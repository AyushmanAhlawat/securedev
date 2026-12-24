package com.securedev.backend.testgate;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.CompanyContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

@Service
public class TestGateImpl implements TestGate {

    static final String RUN_FIRST_MESSAGE = "Run the tests for this commit first";
    static final String FAILED_MESSAGE = "Tests failed for this commit";
    static final String RUNNING_MESSAGE = "The tests for this commit are still running";
    static final String BYPASS_FORBIDDEN_MESSAGE = "Your role does not allow skipping the tests";
    static final int MAX_REASON_LENGTH = 200;

    private final ProjectTestService projectTestService;
    private final WorkspaceTestRunRepository workspaceTestRunRepository;
    private final PermissionService permissionService;
    private final AuditService auditService;
    private final CompanyContext companyContext;

    public TestGateImpl(ProjectTestService projectTestService, WorkspaceTestRunRepository workspaceTestRunRepository,
                        PermissionService permissionService, AuditService auditService, CompanyContext companyContext) {
        this.projectTestService = projectTestService;
        this.workspaceTestRunRepository = workspaceTestRunRepository;
        this.permissionService = permissionService;
        this.auditService = auditService;
        this.companyContext = companyContext;
    }

    @Override
    public TestGateCheck check(String workspaceId, Long sharedProjectId, String commitSha) {
        TestGateMode mode = projectTestService.effectiveGateMode(sharedProjectId);
        int currentVersion = projectTestService.findConfirmedTestDefinition(sharedProjectId)
                .map(ConfirmedTestDefinition::version).orElse(0);
        Optional<WorkspaceTestRun> newestRun = commitSha == null ? Optional.empty() : workspaceTestRunRepository
                .findFirstByCompanyIdAndWorkspaceIdAndCommitShaOrderByWorkspaceTestRunIdDesc(
                        companyContext.requireCompanyId(), workspaceId, commitSha);
        return decide(mode, newestRun, currentVersion);
    }

    /** The whole gate as one pure decision (TestGateDecisionTest covers every combination). */
    static TestGateCheck decide(TestGateMode mode, Optional<WorkspaceTestRun> newestRunOnCommit, int currentDefinitionVersion) {
        TestGateCheck.Verdict verdict = newestRunOnCommit.map(run -> switch (run.getRunState()) {
            case RUNNING -> TestGateCheck.Verdict.RUNNING;
            case FAILED, TIMED_OUT -> TestGateCheck.Verdict.FAILED;
            case PASSED -> !run.isCleanWorkTree() ? TestGateCheck.Verdict.DIRTY_TREE
                    : run.getDefinitionVersion() != currentDefinitionVersion ? TestGateCheck.Verdict.STALE_DEFINITION
                    : TestGateCheck.Verdict.PASSED;
        }).orElse(TestGateCheck.Verdict.NONE);
        boolean passed = verdict == TestGateCheck.Verdict.PASSED;
        String message = passed ? null
                : verdict == TestGateCheck.Verdict.FAILED ? FAILED_MESSAGE
                : verdict == TestGateCheck.Verdict.RUNNING ? RUNNING_MESSAGE
                : RUN_FIRST_MESSAGE;
        return new TestGateCheck(mode, verdict, mode == TestGateMode.REQUIRED && !passed,
                mode == TestGateMode.WARN && !passed, message);
    }

    @Override
    public void requireReleasable(Long actingUserAccountId, String workspaceId, Long sharedProjectId, String action,
                                  String branchName, String commitSha, String bypassReason) {
        TestGateCheck check = check(workspaceId, sharedProjectId, commitSha);
        String what = action + " " + branchName + " @ " + shortSha(commitSha) + " (" + check.verdict() + ")";
        if (check.warned()) {
            auditService.recordAuditEvent(AuditEventType.TEST_GATE_WARNING, actingUserAccountId, sharedProjectId, what);
            return;
        }
        if (!check.blocked()) {
            return;
        }
        String reason = cleanReason(bypassReason);
        if (reason == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, check.message());
        }
        if (!permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId, Permission.PROJECT_TESTS_BYPASS)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, BYPASS_FORBIDDEN_MESSAGE);
        }
        auditService.recordAuditEvent(AuditEventType.TEST_GATE_BYPASSED, actingUserAccountId, sharedProjectId,
                what + ": " + reason);
    }

    /** One line, no control characters, at most 200 characters; null when nothing is left. */
    static String cleanReason(String bypassReason) {
        if (bypassReason == null) {
            return null;
        }
        String oneLine = bypassReason.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
        if (oneLine.isEmpty()) {
            return null;
        }
        return oneLine.length() > MAX_REASON_LENGTH ? oneLine.substring(0, MAX_REASON_LENGTH) : oneLine;
    }

    static String shortSha(String commitSha) {
        return commitSha == null ? "?" : commitSha.substring(0, Math.min(7, commitSha.length()));
    }
}
