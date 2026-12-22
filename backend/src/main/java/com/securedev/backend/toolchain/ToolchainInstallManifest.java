package com.securedev.backend.toolchain;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

/**
 * Size and checksum manifest of one installed version. Also refuses links that point outside the version
 * folder: they would break (or point somewhere else) once the folder is moved and mounted elsewhere.
 *
 * @param manifestSha256 SHA-256 over sorted lines "F &lt;path&gt; &lt;sha256&gt;" / "L &lt;path&gt; &lt;target&gt;"
 */
record ToolchainInstallManifest(long sizeBytes, String manifestSha256) {

    static ToolchainInstallManifest of(Path versionDirectory) throws IOException {
        List<Path> entries;
        try (Stream<Path> walkedEntries = Files.walk(versionDirectory)) {
            entries = walkedEntries.sorted().toList();
        }
        MessageDigest manifestDigest = sha256();
        long sizeBytes = 0;
        for (Path entry : entries) {
            String relativePath = versionDirectory.relativize(entry).toString();
            if (Files.isSymbolicLink(entry)) {
                Path linkTarget = Files.readSymbolicLink(entry);
                requireLinkInside(versionDirectory, entry, linkTarget);
                manifestDigest.update(("L " + relativePath + " " + linkTarget + "\n").getBytes(StandardCharsets.UTF_8));
            } else if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                sizeBytes += Files.size(entry);
                manifestDigest.update(("F " + relativePath + " " + sha256Of(entry) + "\n").getBytes(StandardCharsets.UTF_8));
            }
        }
        return new ToolchainInstallManifest(sizeBytes, HexFormat.of().formatHex(manifestDigest.digest()));
    }

    private static void requireLinkInside(Path versionDirectory, Path link, Path linkTarget) {
        Path resolvedTarget = link.getParent().resolve(linkTarget).normalize();
        if (linkTarget.isAbsolute() || !resolvedTarget.startsWith(versionDirectory.normalize())) {
            throw new ToolchainInstallerException("Install contains a link that points outside its folder");
        }
    }

    private static String sha256Of(Path file) throws IOException {
        MessageDigest fileDigest = sha256();
        try (InputStream fileInput = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[64 * 1024];
            int readCount;
            while ((readCount = fileInput.read(buffer)) > 0) {
                fileDigest.update(buffer, 0, readCount);
            }
        }
        return HexFormat.of().formatHex(fileDigest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is not available", impossible);
        }
    }
}
