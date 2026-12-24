package com.securedev.backend.deploy;

import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.runtime.DockerHostSecurity;
import com.securedev.backend.runtime.OneShotContainerResult;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * J1: Docker runs rootless with seccomp (and AppArmor unless the host uses SELinux), and a probe container really is
 * confined: seccomp mode 2 (filter) and an AppArmor profile in enforce mode.
 */
@Component
public class DockerConfinementCheck implements StartupCheck {

    static final String NAME = "docker-confinement";
    private static final Pattern SECCOMP_LINE = Pattern.compile("^Seccomp:\\s*(\\d+)\\s*$", Pattern.MULTILINE);
    private static final Pattern APPARMOR_LINE = Pattern.compile("^apparmor=(.*)$", Pattern.MULTILINE);

    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final StartupProbes startupProbes;
    private final CompanyFolders companyFolders;
    private final DeploymentProperties deploymentProperties;

    public DockerConfinementCheck(WorkspaceContainerRuntime workspaceContainerRuntime, StartupProbes startupProbes,
                                  CompanyFolders companyFolders, DeploymentProperties deploymentProperties) {
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.startupProbes = startupProbes;
        this.companyFolders = companyFolders;
        this.deploymentProperties = deploymentProperties;
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public List<Result> run() {
        List<Result> results = new ArrayList<>();
        DockerHostSecurity security = workspaceContainerRuntime.dockerHostSecurity();
        results.add(security.rootless() ? Result.pass(NAME, "Docker runs rootless")
                : Result.fail(NAME, "Docker is not rootless (dockerd-rootless-setuptool.sh install; docs/deploy-checklist.md)"));
        results.add(security.seccomp() ? Result.pass(NAME, "seccomp is available")
                : Result.fail(NAME, "Docker reports no seccomp support"));
        if (deploymentProperties.requireAppArmor()) {
            results.add(security.appArmor() ? Result.pass(NAME, "AppArmor is available")
                    : Result.fail(NAME, "Docker reports no AppArmor (or set securedev.deployment.require-app-armor=false on SELinux hosts)"));
        }
        OneShotContainerResult probe = startupProbes.run(companyFolders.dataRootDirectory(), "1000:1000",
                List.of("sh", "-c", "grep '^Seccomp:' /proc/self/status; printf 'apparmor=%s\\n' \"$(cat /proc/self/attr/current 2>/dev/null)\""));
        results.addAll(evaluateProbe(probe.standardOutput(), deploymentProperties.requireAppArmor()));
        return results;
    }

    /** "Seccomp: 2" = a filter is active; AppArmor "&lt;profile&gt; (enforce)". */
    static List<Result> evaluateProbe(String output, boolean requireAppArmor) {
        List<Result> results = new ArrayList<>();
        Matcher seccomp = SECCOMP_LINE.matcher(output == null ? "" : output);
        results.add(seccomp.find() && "2".equals(seccomp.group(1))
                ? Result.pass(NAME, "a workspace container runs with a seccomp filter")
                : Result.fail(NAME, "a workspace container runs without a seccomp filter"));
        if (requireAppArmor) {
            Matcher appArmor = APPARMOR_LINE.matcher(output == null ? "" : output);
            String profile = appArmor.find() ? appArmor.group(1).strip() : "";
            results.add(profile.endsWith("(enforce)") && !profile.startsWith("unconfined")
                    ? Result.pass(NAME, "a workspace container runs under AppArmor profile " + profile.replace(" (enforce)", ""))
                    : Result.fail(NAME, "a workspace container is not confined by AppArmor"));
        }
        return results;
    }
}
