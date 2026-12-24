package com.securedev.backend.sharedstate;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Ports;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * A throwaway Redis for tests, started like securedev-redis: the approved image, user 999, read-only, no
 * capabilities, a password for user "securedev" (default user off), port on 127.0.0.1 only; removed on close.
 */
public final class ScratchRedis implements AutoCloseable {

    public static final String REDIS_IMAGE = "redis@sha256:19f8c410eb398a34e767a57c9fd37cb9fb6e8c7b34439db8e8b856d861c10669";

    private final DockerClient dockerClient;
    private final String containerId;
    private final int port;
    private final String password;

    private ScratchRedis(DockerClient dockerClient, String containerId, int port, String password) {
        this.dockerClient = dockerClient;
        this.containerId = containerId;
        this.port = port;
        this.password = password;
    }

    public static boolean imageAvailable() {
        try (DockerClient client = DockerTestSupport.createDockerClient()) {
            client.inspectImageCmd(REDIS_IMAGE).exec();
            return true;
        } catch (Exception unavailable) {
            return false;
        }
    }

    public static ScratchRedis start() throws InterruptedException {
        String password = HexFormat.of().formatHex(new SecureRandom().generateSeed(16));
        DockerClient dockerClient = DockerTestSupport.createDockerClient();
        ExposedPort redisPort = ExposedPort.tcp(6379);
        Ports ports = new Ports();
        ports.bind(redisPort, new Ports.Binding("127.0.0.1", null));
        String containerId = dockerClient.createContainerCmd(REDIS_IMAGE)
                .withName("securedev-itest-redis-" + UUID.randomUUID().toString().substring(0, 8))
                .withCmd(List.of("redis-server", "--user", "default", "off", "--user", "securedev", "on", ">" + password,
                        "~*", "&*", "+@all", "-@dangerous", "+info", "--save", "", "--appendonly", "no"))
                .withLabels(Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                        "securedev.instance", "itest"))
                .withExposedPorts(redisPort)
                // The same hardening as securedev-redis (docs/local-setup.md §4b): a broken flag fails these tests.
                .withUser("999:999")
                .withHostConfig(HostConfig.newHostConfig().withPortBindings(ports).withMemory(256L * 1024 * 1024)
                        .withReadonlyRootfs(true).withTmpFs(Map.of("/tmp", "")).withCapDrop(com.github.dockerjava.api.model.Capability.values())
                        .withSecurityOpts(List.of("no-new-privileges")))
                .exec().getId();
        dockerClient.startContainerCmd(containerId).exec();
        int port = Integer.parseInt(dockerClient.inspectContainerCmd(containerId).exec().getNetworkSettings().getPorts()
                .getBindings().get(redisPort)[0].getHostPortSpec());
        ScratchRedis redis = new ScratchRedis(dockerClient, containerId, port, password);
        redis.waitUntilReady();
        return redis;
    }

    public int port() {
        return port;
    }

    public String password() {
        return password;
    }

    /** A template on this Redis (the caller closes the factory via {@link #close} of the returned holder). */
    public LettuceConnectionFactory connectionFactory() {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration("127.0.0.1", port);
        configuration.setUsername("securedev");
        configuration.setPassword(password);
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        factory.start();
        return factory;
    }

    private void waitUntilReady() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline) {
            LettuceConnectionFactory factory = connectionFactory();
            try {
                new StringRedisTemplate(factory).opsForValue().get("ping");
                return;
            } catch (RuntimeException notYet) {
                Thread.sleep(500);
            } finally {
                factory.destroy();
            }
        }
        throw new IllegalStateException("scratch Redis did not start");
    }

    @Override
    public void close() {
        try {
            dockerClient.removeContainerCmd(containerId).withForce(true).withRemoveVolumes(true).exec();
        } finally {
            try {
                dockerClient.close();
            } catch (IOException ignored) {
                // closing the client only
            }
        }
    }
}
