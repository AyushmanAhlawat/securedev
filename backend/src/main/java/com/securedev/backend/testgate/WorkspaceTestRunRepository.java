package com.securedev.backend.testgate;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface WorkspaceTestRunRepository extends TenantRepository<WorkspaceTestRun, Long> {

    Optional<WorkspaceTestRun> findByCompanyIdAndWorkspaceTestRunId(Long companyId, Long workspaceTestRunId);

    List<WorkspaceTestRun> findByCompanyIdAndWorkspaceIdOrderByWorkspaceTestRunIdDesc(Long companyId, String workspaceId);

    /** The newest run of this workspace on this commit (the one the gate looks at). */
    Optional<WorkspaceTestRun> findFirstByCompanyIdAndWorkspaceIdAndCommitShaOrderByWorkspaceTestRunIdDesc(
            Long companyId, String workspaceId, String commitSha);

    Optional<WorkspaceTestRun> findFirstByCompanyIdAndWorkspaceIdOrderByWorkspaceTestRunIdDesc(Long companyId,
                                                                                              String workspaceId);

    /** The live log while a run is RUNNING (the runner's output thread; never after the run finished). */
    @Modifying
    @Transactional
    @Query("UPDATE WorkspaceTestRun r SET r.testLog = :testLog, r.logTruncated = :logTruncated WHERE r.companyId = :companyId "
            + "AND r.workspaceTestRunId = :workspaceTestRunId AND r.runState = com.securedev.backend.testgate.TestRunState.RUNNING")
    int updateRunningLog(@Param("companyId") Long companyId, @Param("workspaceTestRunId") Long workspaceTestRunId,
                         @Param("testLog") String testLog, @Param("logTruncated") boolean logTruncated);

    @AllCompanies("start-up recovery: test runs left RUNNING by a stopped server")
    List<WorkspaceTestRun> findAllByRunState(TestRunState runState);
}
