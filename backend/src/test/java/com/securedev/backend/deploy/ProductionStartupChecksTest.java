package com.securedev.backend.deploy;

import com.securedev.backend.runtime.RuntimeInstanceProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** J1: the production start-up checks' logic (the Linux-only parts are verified on the server: deploy-checklist). */
class ProductionStartupChecksTest {

    @Test
    void onlyDevelopmentOrProductionIsAccepted() {
        assertFalse(new DeploymentProperties("development", "", 64, true, "/etc/subuid").production());
        assertTrue(new DeploymentProperties("production", "", 64, true, "/etc/subuid").production());
        for (String typo : List.of("prod", "Production", "", "staging")) {
            assertThrows(IllegalArgumentException.class, () -> new DeploymentProperties(typo, "", 64, true, "/etc/subuid"), typo);
        }
    }

    @Test
    void aFailStopsTheStartAWarnDoesNotAndDevelopmentRunsNothing() {
        List<String> ran = new ArrayList<>();
        StartupCheck failing = check(2, ran, StartupCheck.Result.fail("b", "bad"));
        StartupCheck warning = check(1, ran, StartupCheck.Result.warn("a", "meh"));
        StartupCheck throwing = new StartupCheck() {
            public int order() { return 3; }
            public List<Result> run() { ran.add("c"); throw new IllegalStateException("secret detail"); }
        };

        new ProductionStartupVerifier(new DeploymentProperties("development", "", 64, true, "/etc/subuid"),
                List.of(failing, warning)).start();
        assertEquals(List.of(), ran, "development runs no production check");

        ProductionStartupVerifier production = new ProductionStartupVerifier(
                new DeploymentProperties("production", "", 64, true, "/etc/subuid"), List.of(failing, warning, throwing));
        IllegalStateException refused = assertThrows(IllegalStateException.class, production::start);
        assertEquals(List.of("a", "b", "c"), ran, "in order, all of them");
        assertTrue(refused.getMessage().contains("b") && refused.getMessage().contains("ProductionStartupChecksTest"));
        assertFalse(refused.getMessage().contains("secret detail"), "only the exception's class");

        ran.clear();
        new ProductionStartupVerifier(new DeploymentProperties("production", "", 64, true, "/etc/subuid"),
                List.of(warning)).start();
        assertEquals(List.of("a"), ran, "a warning alone starts");
    }

    @Test
    void theRootlessMappingFollowsSubuid() {
        String subuid = "other:100000:65536\nsecuredev:231072:65536\n";
        RootlessUidMapping mapping = RootlessUidMapping.parse(subuid, "securedev", 1001).orElseThrow();
        assertEquals(1001, mapping.hostUidOf(0), "container root = the daemon's user");
        assertEquals(232071, mapping.hostUidOf(1000), "dev");
        assertEquals(232070, mapping.hostUidOf(999), "services");
        assertEquals(231172, mapping.hostUidOf(101), "gateways");
        assertEquals(241072, mapping.hostUidOf(10001), "Verdaccio");
        assertEquals(Optional.empty(), RootlessUidMapping.parse(subuid, "nobody", 4242));
        assertEquals(231072, RootlessUidMapping.parse("1001:231072:65536", "securedev", 1001).orElseThrow().subordinateStart());
        assertThrows(IllegalArgumentException.class, () -> mapping.hostUidOf(70000));
    }

    @Test
    void addressPoolsAreCountedFromDaemonJson() {
        var mapper = JsonMapper.builder().build();
        assertEquals(256, AddressPoolCheck.networksIn(mapper.readTree(
                "{\"default-address-pools\":[{\"base\":\"10.210.0.0/16\",\"size\":24}]}")));
        assertEquals(64 + 16, AddressPoolCheck.networksIn(mapper.readTree(
                "{\"default-address-pools\":[{\"base\":\"10.0.0.0/18\",\"size\":24},{\"base\":\"10.9.0.0/16\",\"size\":20}]}")));
        assertEquals(AddressPoolCheck.DOCKER_DEFAULT_NETWORKS, AddressPoolCheck.networksIn(mapper.readTree("{}")));
        DeploymentProperties production = new DeploymentProperties("production", "/does/not/exist.json", 64, true, "/etc/subuid");
        StartupCheck.Result result = new AddressPoolCheck(production, mapper).run().getFirst();
        assertEquals(StartupCheck.Status.WARN, result.status(), "31 default networks < 64");
    }

    @Test
    void aProbeMustShowASeccompFilterAndAnEnforcedAppArmorProfile() {
        assertTrue(DockerConfinementCheck.evaluateProbe("Seccomp:\t2\napparmor=docker-default (enforce)\n", true)
                .stream().allMatch(result -> result.status() == StartupCheck.Status.PASS));
        assertEquals(StartupCheck.Status.FAIL,
                DockerConfinementCheck.evaluateProbe("Seccomp:\t0\napparmor=docker-default (enforce)\n", true).getFirst().status());
        assertEquals(StartupCheck.Status.FAIL,
                DockerConfinementCheck.evaluateProbe("Seccomp:\t2\napparmor=unconfined\n", true).get(1).status());
        assertEquals(StartupCheck.Status.FAIL,
                DockerConfinementCheck.evaluateProbe("Seccomp:\t2\napparmor=docker-default (complain)\n", true).get(1).status());
        assertEquals(1, DockerConfinementCheck.evaluateProbe("Seccomp:\t2\n", false).size(), "SELinux hosts: seccomp only");
    }

    @Test
    void adoptUnlabelledMustBeOffInProduction() {
        assertEquals(StartupCheck.Status.FAIL, new AdoptUnlabelledCheck(new RuntimeInstanceProperties("prod", true)).run().getFirst().status());
        assertEquals(StartupCheck.Status.PASS, new AdoptUnlabelledCheck(new RuntimeInstanceProperties("prod", false)).run().getFirst().status());
    }

    @Test
    void aclsAreSetOnceRecursivelyThenOnlyOnTheFolder() throws Exception {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("securedev-acl");
        List<List<String>> commands = new ArrayList<>();
        HostCommandRunner runner = (command, timeout) -> {
            commands.add(command);
            return new HostCommandRunner.HostCommandResult(0, "");
        };
        RootlessFolderAccessCheck check = new RootlessFolderAccessCheck(
                new DeploymentProperties("production", "", 64, true, "/etc/subuid"), null, runner, java.util.Map.of());
        RootlessUidMapping mapping = new RootlessUidMapping(1001, 231072, 65536);
        assertEquals(StartupCheck.Status.PASS, check.grantAccess(root.resolve("data"), List.of(1000L, 999L), mapping).status());
        assertEquals(List.of(List.of("setfacl", "-R", "-m", "u:232071:rwX,u:232070:rwX,u:1001:rwX,m::rwx", root.resolve("data").toString()),
                List.of("find", root.resolve("data").toString(), "-type", "d", "-exec", "setfacl", "-m",
                        "d:u:232071:rwX,d:u:232070:rwX,d:u:1001:rwX,d:m::rwx", "{}", "+")), commands);
        commands.clear();
        check.grantAccess(root.resolve("data"), List.of(1000L, 999L), mapping);
        assertEquals(1, commands.size(), "the second start: only the folder itself");
        assertEquals("setfacl", commands.getFirst().getFirst());
        assertFalse(commands.getFirst().contains("-R"));

        HostCommandRunner failing = (command, timeout) -> new HostCommandRunner.HostCommandResult(1, "Operation not supported");
        RootlessFolderAccessCheck noAcl = new RootlessFolderAccessCheck(
                new DeploymentProperties("production", "", 64, true, "/etc/subuid"), null, failing, java.util.Map.of());
        StartupCheck.Result refused = noAcl.grantAccess(root.resolve("data2"), List.of(1000L), mapping);
        assertEquals(StartupCheck.Status.FAIL, refused.status());
        assertTrue(refused.message().contains("acl package"));
    }

    private static StartupCheck check(int order, List<String> ran, StartupCheck.Result result) {
        return new StartupCheck() {
            public int order() { return order; }
            public List<Result> run() { ran.add(result.check()); return List.of(result); }
        };
    }
}
