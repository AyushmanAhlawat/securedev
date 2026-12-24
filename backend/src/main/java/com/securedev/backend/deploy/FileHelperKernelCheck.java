package com.securedev.backend.deploy;

import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.file.DockerWorkspaceFileHelper;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.OneShotContainerResult;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * C2-G5 (J1): the file helper's self-test (openat2 / renameat2) on THIS server's kernel and architecture, at start.
 * A failure is a WARN, not a refused start: every file operation then answers the existing 503.
 */
@Component
public class FileHelperKernelCheck implements StartupCheck {

    static final String NAME = "file-helper-kernel";

    private final StartupProbes startupProbes;
    private final CompanyFolders companyFolders;
    private final DockerWorkspaceFileHelper dockerWorkspaceFileHelper;

    public FileHelperKernelCheck(StartupProbes startupProbes, CompanyFolders companyFolders,
                                 DockerWorkspaceFileHelper dockerWorkspaceFileHelper) {
        this.startupProbes = startupProbes;
        this.companyFolders = companyFolders;
        this.dockerWorkspaceFileHelper = dockerWorkspaceFileHelper;
    }

    @Override
    public int order() {
        return 60;
    }

    @Override
    public List<Result> run() {
        OneShotContainerResult selfTest = startupProbes.run(companyFolders.dataRootDirectory(), "1000:1000",
                List.of(DockerWorkspaceContainerRuntime.FILE_HELPER_PATH, "self-test"));
        boolean supported = selfTest.exitCode() == 0;
        dockerWorkspaceFileHelper.recordStartupSelfTest(supported);
        return List.of(supported ? Result.pass(NAME, "openat2/renameat2 available")
                : Result.warn(NAME, "the file helper's self-test failed (exit " + selfTest.exitCode()
                        + "): file operations answer 503 until the kernel is Linux 5.6+"));
    }
}
