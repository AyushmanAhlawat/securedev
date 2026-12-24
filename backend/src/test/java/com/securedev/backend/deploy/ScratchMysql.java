package com.securedev.backend.deploy;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Ports;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.WorkspaceContainerLabels;

import java.io.IOException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * A throwaway MySQL from the approved image for tests (label securedev.instance=itest, host port on 127.0.0.1 only,
 * random root password); removed with its volume on close.
 */
public final class ScratchMysql implements AutoCloseable {

    public static final String MYSQL_IMAGE = "mysql@sha256:625f74ddf93652d9d0f8d4ea7d741b9189554a5e96d27bb770abd0902d89c6e3";

    private final DockerClient dockerClient;
    private final String containerId;
    private final int port;
    private final String rootPassword;

    private ScratchMysql(DockerClient dockerClient, String containerId, int port, String rootPassword) {
        this.dockerClient = dockerClient;
        this.containerId = containerId;
        this.port = port;
        this.rootPassword = rootPassword;
    }

    public static boolean imageAvailable() {
        try (DockerClient client = DockerTestSupport.createDockerClient()) {
            client.inspectImageCmd(MYSQL_IMAGE).exec();
            return true;
        } catch (Exception unavailable) {
            return false;
        }
    }

    /** Started and answering (three successful SELECT 1 in a row); the databases are created utf8mb4_unicode_ci. */
    public static ScratchMysql start(String... databases) throws InterruptedException, SQLException {
        String rootPassword = HexFormat.of().formatHex(new SecureRandom().generateSeed(16));
        DockerClient dockerClient = DockerTestSupport.createDockerClient();
        ExposedPort mysqlPort = ExposedPort.tcp(3306);
        Ports ports = new Ports();
        ports.bind(mysqlPort, new Ports.Binding("127.0.0.1", null));
        String containerId = dockerClient.createContainerCmd(MYSQL_IMAGE)
                .withName("securedev-itest-mysql-" + UUID.randomUUID().toString().substring(0, 8))
                .withEnv("MYSQL_ROOT_PASSWORD=" + rootPassword)
                .withLabels(Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                        "securedev.instance", "itest"))
                .withExposedPorts(mysqlPort)
                .withHostConfig(HostConfig.newHostConfig().withPortBindings(ports).withMemory(1024L * 1024 * 1024))
                .exec().getId();
        dockerClient.startContainerCmd(containerId).exec();
        int port = Integer.parseInt(dockerClient.inspectContainerCmd(containerId).exec().getNetworkSettings().getPorts()
                .getBindings().get(mysqlPort)[0].getHostPortSpec());
        ScratchMysql mysql = new ScratchMysql(dockerClient, containerId, port, rootPassword);
        try {
            mysql.waitUntilReady();
            try (Connection root = mysql.root(""); Statement statement = root.createStatement()) {
                for (String database : databases) {
                    statement.execute("CREATE DATABASE " + database + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
                }
            }
            return mysql;
        } catch (InterruptedException | SQLException | RuntimeException startFailure) {
            mysql.close();
            throw startFailure;
        }
    }

    public int port() {
        return port;
    }

    public String rootPassword() {
        return rootPassword;
    }

    public String url(String database) {
        return "jdbc:mysql://127.0.0.1:" + port + "/" + database + "?allowPublicKeyRetrieval=true&useSSL=false";
    }

    public Connection root(String database) throws SQLException {
        return DriverManager.getConnection(url(database), "root", rootPassword);
    }

    private void waitUntilReady() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        int successes = 0;
        while (System.nanoTime() < deadline) {
            try (Connection connection = root(""); Statement statement = connection.createStatement()) {
                statement.execute("SELECT 1");
                if (++successes == 3) {
                    return;
                }
            } catch (SQLException notYet) {
                successes = 0;
            }
            Thread.sleep(1000);
        }
        throw new IllegalStateException("scratch MySQL did not start");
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
