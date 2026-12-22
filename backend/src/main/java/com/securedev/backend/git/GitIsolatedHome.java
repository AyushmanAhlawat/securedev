package com.securedev.backend.git;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * An empty HOME for every git process SecureDev runs, so git never reads the server user's
 * ~/.gitconfig, ~/.git-credentials or similar. Created once per JVM under the system temp dir.
 */
final class GitIsolatedHome {

    private static Path gitHomeDirectoryPath;

    private GitIsolatedHome() {
    }

    /** Random name + owner-only permissions: another local user can't create or fill it first. */
    static synchronized Path getGitHomeDirectoryPath() {
        if (gitHomeDirectoryPath == null) {
            try {
                Path createdDirectoryPath = Files.createTempDirectory("securedev-git-home-",
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
                createdDirectoryPath.toFile().deleteOnExit();
                gitHomeDirectoryPath = createdDirectoryPath;
            } catch (IOException | UnsupportedOperationException creationFailure) {
                throw new IllegalStateException("Could not create SecureDev's git home folder", creationFailure);
            }
        }
        return gitHomeDirectoryPath;
    }
}
