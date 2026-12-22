package com.securedev.backend.runtime;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;

import java.time.Duration;

/** Docker-backed tests run only when a Docker daemon AND the securedev-base:1 image are present. */
public final class DockerTestSupport {

    public static final String BASE_IMAGE = "securedev-base:1";

    private DockerTestSupport() {
    }

    public static String dockerHost() {
        String dockerHostFromEnvironment = System.getenv("DOCKER_HOST");
        return dockerHostFromEnvironment == null || dockerHostFromEnvironment.isBlank()
                ? "unix:///var/run/docker.sock"
                : dockerHostFromEnvironment;
    }

    public static DockerClient createDockerClient() {
        DockerClientConfig dockerClientConfig = DefaultDockerClientConfig.createDefaultConfigBuilder()
                .withDockerHost(dockerHost())
                .build();
        return DockerClientImpl.getInstance(dockerClientConfig, new ApacheDockerHttpClient.Builder()
                .dockerHost(dockerClientConfig.getDockerHost())
                .connectionTimeout(Duration.ofSeconds(2))
                .responseTimeout(Duration.ofSeconds(10))
                .build());
    }

    /**
     * A fresh installation id for one test run (I2-B1): the runtime then only sees and touches objects this test
     * created, never the developer's live containers and networks on the same Docker.
     */
    public static RuntimeInstanceProperties testRuntimeInstance() {
        return new RuntimeInstanceProperties("test-" + java.util.UUID.randomUUID(), false);
    }

    /** Used by {@code @EnabledIf}. */
    public static boolean dockerWithBaseImageAvailable() {
        try (DockerClient dockerClient = createDockerClient()) {
            dockerClient.inspectImageCmd(BASE_IMAGE).exec();
            return true;
        } catch (Exception dockerUnavailable) {
            return false;
        }
    }
}
