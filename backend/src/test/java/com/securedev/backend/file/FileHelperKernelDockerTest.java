package com.securedev.backend.file;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Feature C2: the helper's kernel self-test in a real container. Native image: operations work. Emulated image (amd64
 * on an arm64 Mac: no openat2): every operation is a 503 with a clear message, nothing is written — never a 500.
 */
@EnabledIf("com.securedev.backend.file.FileHelperContainerFixture#dockerWithImageUnderTest")
class FileHelperKernelDockerTest {

    @Test
    void operationsWorkOnlyWhereTheKernelHasOpenat2() throws Exception {
        try (FileHelperContainerFixture fixture = new FileHelperContainerFixture(null)) {
            Files.writeString(fixture.workTree.resolve("README.md"), "readme\n");
            List<Supplier<?>> operations = List.of(
                    () -> fixture.listService.listFiles(fixture.workspaceId, ""),
                    () -> fixture.contentService.readFileContent(fixture.workspaceId, "README.md"),
                    () -> fixture.contentService.saveFileContent(fixture.workspaceId, "README.md", "saved\n", null),
                    () -> fixture.creationService.createFile(fixture.workspaceId, "new.txt", "x"),
                    () -> fixture.creationService.createFolder(fixture.workspaceId, "folder"));

            if (!FileHelperContainerFixture.emulated()) {
                operations.forEach(Supplier::get);
                assertEquals("saved\n", Files.readString(fixture.workTree.resolve("README.md")));
                return;
            }
            for (Supplier<?> operation : operations) {
                ResponseStatusException unavailable = assertThrows(ResponseStatusException.class, operation::get);
                assertEquals(503, unavailable.getStatusCode().value());
                assertEquals("File operations are unavailable on this server (kernel too old)", unavailable.getReason());
            }
            assertEquals("readme\n", Files.readString(fixture.workTree.resolve("README.md")));
            assertFalse(Files.exists(fixture.workTree.resolve("new.txt")));
            assertFalse(Files.exists(fixture.workTree.resolve("folder")));
            System.out.println("C2 kernel check (" + FileHelperContainerFixture.imageName()
                    + ", emulated): every operation answered 503, nothing written");
        }
    }
}
