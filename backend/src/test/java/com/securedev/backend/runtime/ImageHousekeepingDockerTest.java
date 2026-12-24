package com.securedev.backend.runtime;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.BuildImageResultCallback;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.util.FileSystemUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** J5.2: only untagged builds with the label go; the current tag stays. Own label value: never the live images. */
@EnabledIf("com.securedev.backend.runtime.DockerTestSupport#dockerWithBaseImageAvailable")
class ImageHousekeepingDockerTest {

    @Test
    void thePreviousBuildOfARebuiltImageIsRemovedTheCurrentOneStays() throws Exception {
        String label = "itest-hk-" + UUID.randomUUID().toString().substring(0, 8);
        String tag = "securedev-" + label + ":1";
        Path context = Files.createTempDirectory("securedev-itest-hk");
        try (DockerClient dockerClient = DockerTestSupport.createDockerClient()) {
            String first = build(dockerClient, context, label, tag, "1");
            String second = build(dockerClient, context, label, tag, "2");
            assertTrue(!first.equals(second), "two builds");
            WorkspaceContainerRuntime runtime = new DockerWorkspaceContainerRuntime(new WorkspaceRuntimeProperties(
                    DockerTestSupport.dockerHost(), DockerTestSupport.BASE_IMAGE, "t", 1.0, 1L, 1, Duration.ofMinutes(1), 1,
                    "w", "c", "t", List.of()), DockerTestSupport.testRuntimeInstance());
            assertEquals(1, runtime.removeDanglingImages("securedev.image=" + label));
            List<String> left = dockerClient.listImagesCmd().withLabelFilter("securedev.image=" + label).exec()
                    .stream().map(image -> image.getId()).toList();
            assertEquals(1, left.size());
            assertTrue(left.getFirst().replace("sha256:", "").startsWith(second), "the current build stays");
        } finally {
            try (DockerClient dockerClient = DockerTestSupport.createDockerClient()) {
                dockerClient.listImagesCmd().withLabelFilter("securedev.image=" + label).exec()
                        .forEach(image -> dockerClient.removeImageCmd(image.getId()).withForce(true).exec());
            }
            FileSystemUtils.deleteRecursively(context);
        }
    }

    private static String build(DockerClient dockerClient, Path context, String label, String tag, String build) throws Exception {
        Files.writeString(context.resolve("Dockerfile"), "FROM " + DockerTestSupport.BASE_IMAGE + "\nLABEL securedev.image=" + label
                + " build=" + build + "\n");
        return dockerClient.buildImageCmd(context.toFile()).withTags(Set.of(tag)).withPull(false)
                .exec(new BuildImageResultCallback()).awaitImageId();
    }
}
