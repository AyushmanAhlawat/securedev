package com.securedev.backend.file;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** A file's version is the SHA-256 (hex) of its bytes; sent as a strong ETag and checked via If-Match. */
final class FileContentVersions {

    private FileContentVersions() {
    }

    static String versionOf(byte[] fileBytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(fileBytes));
        } catch (NoSuchAlgorithmException missingSha256) {
            throw new IllegalStateException("SHA-256 is not available", missingSha256);
        }
    }

    static String versionOf(String fileText) {
        return versionOf(fileText.getBytes(StandardCharsets.UTF_8));
    }

    static String toEntityTag(String version) {
        return "\"" + version + "\"";
    }

    /**
     * The version a save expects: If-Match wins over the body field; null = no check (old clients).
     * "*" means "any existing file", which every save requires anyway. A weak or listed tag never matches.
     */
    static String expectedVersionOf(String ifMatchHeader, String expectedVersionField) {
        if (ifMatchHeader != null && !ifMatchHeader.isBlank()) {
            String entityTag = ifMatchHeader.strip();
            if (entityTag.equals("*")) {
                return null;
            }
            if (entityTag.length() >= 2 && entityTag.startsWith("\"") && entityTag.endsWith("\"")) {
                return entityTag.substring(1, entityTag.length() - 1);
            }
            return entityTag;
        }
        return expectedVersionField == null || expectedVersionField.isBlank() ? null : expectedVersionField.strip();
    }
}
