package com.securedev.backend.testgate;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.TestCompanies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Feature T: the gate matrix — OFF / WARN / REQUIRED × passed / failed / timed out / none / running / stale
 * definition / dirty tree × with and without bypass (and the permission for it).
 */
class TestGateDecisionTest {

    private static final int CURRENT_VERSION = 3;
    private static final String SHA = "a".repeat(40);

    /** The newest run on the commit for each situation (empty = no run). */
    private static final Map<String, Optional<WorkspaceTestRun>> SITUATIONS = Map.of(
            "passed", Optional.of(run(TestRunState.PASSED, true, CURRENT_VERSION)),
            "failed", Optional.of(run(TestRunState.FAILED, true, CURRENT_VERSION)),
            "timed out", Optional.of(run(TestRunState.TIMED_OUT, true, CURRENT_VERSION)),
            "none", Optional.empty(),
            "running", Optional.of(run(TestRunState.RUNNING, true, CURRENT_VERSION)),
            "stale definition", Optional.of(run(TestRunState.PASSED, true, CURRENT_VERSION - 1)),
            "dirty tree", Optional.of(run(TestRunState.PASSED, false, CURRENT_VERSION)));

    private static final Map<String, TestGateCheck.Verdict> VERDICTS = Map.of(
            "passed", TestGateCheck.Verdict.PASSED, "failed", TestGateCheck.Verdict.FAILED,
            "timed out", TestGateCheck.Verdict.FAILED, "none", TestGateCheck.Verdict.NONE,
            "running", TestGateCheck.Verdict.RUNNING, "stale definition", TestGateCheck.Verdict.STALE_DEFINITION,
            "dirty tree", TestGateCheck.Verdict.DIRTY_TREE);

    @ParameterizedTest
    @EnumSource(TestGateMode.class)
    void everySituationInEveryMode(TestGateMode mode) {
        SITUATIONS.forEach((situation, run) -> {
            TestGateCheck check = TestGateImpl.decide(mode, run, CURRENT_VERSION);
            boolean passed = situation.equals("passed");
            assertEquals(VERDICTS.get(situation), check.verdict(), situation);
            assertEquals(mode == TestGateMode.REQUIRED && !passed, check.blocked(), mode + " " + situation);
            assertEquals(mode == TestGateMode.WARN && !passed, check.warned(), mode + " " + situation);
            String expectedMessage = passed ? null
                    : situation.equals("failed") || situation.equals("timed out") ? "Tests failed for this commit"
                    : situation.equals("running") ? "The tests for this commit are still running"
                    : "Run the tests for this commit first";
            assertEquals(expectedMessage, check.message(), situation);
        });
    }

    @Test
    void requiredBlocksWithoutAReasonAndNeedsThePermissionToBypass() {
        for (String situation : List.of("failed", "none", "stale definition", "dirty tree", "running")) {
            Fixture fixture = new Fixture(TestGateMode.REQUIRED, SITUATIONS.get(situation), false);
            ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                    () -> fixture.gate.requireReleasable(7L, "ws-1", 2L, "push", "b", SHA, null));
            assertEquals(409, refused.getStatusCode().value(), situation);
            assertEquals(403, assertThrows(ResponseStatusException.class,
                    () -> fixture.gate.requireReleasable(7L, "ws-1", 2L, "push", "b", SHA, "hotfix")).getStatusCode().value());
            assertEquals(409, assertThrows(ResponseStatusException.class,
                    () -> fixture.gate.requireReleasable(7L, "ws-1", 2L, "push", "b", SHA, " \n\t ")).getStatusCode().value(),
                    "a blank reason is no reason");
            verify(fixture.auditService, never()).recordAuditEvent(any(), any(), any(), anyString());
        }
        Fixture permitted = new Fixture(TestGateMode.REQUIRED, Optional.empty(), true);
        permitted.gate.requireReleasable(7L, "ws-1", 2L, "push", "securedev/x/fix", SHA, "prod is down\nlink: x");
        verify(permitted.auditService).recordAuditEvent(AuditEventType.TEST_GATE_BYPASSED, 7L, 2L,
                "push securedev/x/fix @ aaaaaaa (NONE): prod is down link: x");
    }

    @Test
    void passedOrOffNeedNothingAndWarnIsRecorded() {
        Fixture passed = new Fixture(TestGateMode.REQUIRED, SITUATIONS.get("passed"), false);
        passed.gate.requireReleasable(7L, "ws-1", 2L, "push", "b", SHA, null);
        Fixture off = new Fixture(TestGateMode.OFF, Optional.empty(), false);
        off.gate.requireReleasable(7L, "ws-1", 2L, "push", "b", SHA, null);
        verify(passed.auditService, never()).recordAuditEvent(any(), any(), any(), anyString());
        verify(off.auditService, never()).recordAuditEvent(any(), any(), any(), anyString());

        Fixture warn = new Fixture(TestGateMode.WARN, SITUATIONS.get("failed"), false);
        warn.gate.requireReleasable(7L, "ws-1", 2L, "pull request", "b", SHA, null);
        verify(warn.auditService).recordAuditEvent(AuditEventType.TEST_GATE_WARNING, 7L, 2L, "pull request b @ aaaaaaa (FAILED)");
    }

    @Test
    void aBypassReasonIsOneCappedLine() {
        assertEquals(200, TestGateImpl.cleanReason("x".repeat(500)).length());
        assertEquals("a b", TestGateImpl.cleanReason("a\u0000\r\nb"));
        assertEquals(null, TestGateImpl.cleanReason("   "));
    }

    private static WorkspaceTestRun run(TestRunState state, boolean clean, int version) {
        WorkspaceTestRun run = new WorkspaceTestRun(1L, "ws-1", 2L, 7L, SHA, clean, version, 1, Instant.now());
        if (state != TestRunState.RUNNING) {
            run.finish(state, null, 0, null, null, "", false, Instant.now());
        }
        return run;
    }

    private static final class Fixture {
        final AuditService auditService = mock(AuditService.class);
        final TestGateImpl gate;

        Fixture(TestGateMode mode, Optional<WorkspaceTestRun> newestRun, boolean mayBypass) {
            ProjectTestService projectTestService = mock(ProjectTestService.class);
            when(projectTestService.effectiveGateMode(2L)).thenReturn(mode);
            when(projectTestService.findConfirmedTestDefinition(2L)).thenReturn(Optional.of(
                    new ConfirmedTestDefinition(CURRENT_VERSION, new TestDefinition(List.of("npm test"), null, 600))));
            WorkspaceTestRunRepository repository = mock(WorkspaceTestRunRepository.class);
            when(repository.findFirstByCompanyIdAndWorkspaceIdAndCommitShaOrderByWorkspaceTestRunIdDesc(1L, "ws-1", SHA))
                    .thenReturn(newestRun);
            PermissionService permissionService = mock(PermissionService.class);
            when(permissionService.hasProjectPermission(eq(7L), eq(2L), eq(Permission.PROJECT_TESTS_BYPASS))).thenReturn(mayBypass);
            gate = new TestGateImpl(projectTestService, repository, permissionService, auditService,
                    TestCompanies.fixedContext(1L));
        }
    }
}
