package com.securedev.backend.toolchain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Database access for ToolchainInstall. Used only inside the toolchain package. */
public interface ToolchainInstallRepository extends JpaRepository<ToolchainInstall, Long> {

    Optional<ToolchainInstall> findByToolNameAndToolVersionAndArchitecture(String toolName, String toolVersion,
                                                                             String architecture);

    List<ToolchainInstall> findAllByArchitecture(String architecture);

    /** Startup: installs cut short by a restart will never finish. */
    @Modifying
    @Query("""
            UPDATE ToolchainInstall t SET t.state = :failedState, t.failureReason = :safeFailureReason
            WHERE t.state IN :unfinishedStates
            """)
    int failUnfinishedToolchainInstalls(@Param("unfinishedStates") Collection<ToolchainInstallState> unfinishedStates,
                                        @Param("failedState") ToolchainInstallState failedState,
                                        @Param("safeFailureReason") String safeFailureReason);
}
