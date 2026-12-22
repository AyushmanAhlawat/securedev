package com.securedev.backend.preview;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** What the preview origin never forwards, decided from the request alone (no I/O). */
final class PreviewRequestRules {

    private static final int MAX_DECODE_ROUNDS = 3;

    private PreviewRequestRules() {
    }

    /**
     * Source-exposure paths: Vite's file access outside the root ({@code /@fs/}), any {@code .git}, {@code .env*} or
     * {@code .securedev} segment, {@code node_modules/.cache}, {@code ..}, and SecureDev's own {@code /__securedev/}.
     * Checked on every percent-decoded form (so {@code %2e%67it} or {@code %252e} are caught), case-insensitively.
     *
     * @param rawPath the request path as the client sent it, without the query
     */
    static boolean isBlockedPath(String rawPath) {
        if (rawPath == null || rawPath.isEmpty() || rawPath.charAt(0) != '/') {
            return true;
        }
        String current = rawPath;
        for (int round = 0; round <= MAX_DECODE_ROUNDS; round++) {
            if (isBlockedForm(current)) {
                return true;
            }
            String decoded = percentDecodeOnce(current);
            if (decoded == null) {
                return true; // malformed escape
            }
            if (decoded.equals(current)) {
                return false;
            }
            current = decoded;
        }
        return true; // still encoded after several rounds: nobody needs that
    }

    private static boolean isBlockedForm(String path) {
        if (path.indexOf('\0') >= 0) {
            return true;
        }
        String normalized = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (normalized.startsWith("/__securedev/") || normalized.equals("/__securedev")) {
            return true;
        }
        if (normalized.contains("node_modules/.cache")) {
            return true;
        }
        boolean firstSegment = true;
        for (String rawSegment : normalized.split("/")) {
            // Path parameters ("/.git;x=1") do not hide a segment.
            String segment = rawSegment.contains(";") ? rawSegment.substring(0, rawSegment.indexOf(';')) : rawSegment;
            if (segment.isEmpty()) {
                continue;
            }
            if (firstSegment && segment.equals("@fs")) {
                return true;
            }
            firstSegment = false;
            if (segment.equals("..") || segment.equals(".git") || segment.equals(".securedev") || segment.startsWith(".env")) {
                return true;
            }
        }
        return false;
    }

    /** @return the decoded path, or null for a malformed escape ("+" stays "+": this is a path, not a form) */
    private static String percentDecodeOnce(String path) {
        if (path.indexOf('%') < 0) {
            return path;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(path.length());
        for (int index = 0; index < path.length(); index++) {
            char character = path.charAt(index);
            if (character == '%') {
                if (index + 2 >= path.length()) {
                    return null;
                }
                int high = Character.digit(path.charAt(index + 1), 16);
                int low = Character.digit(path.charAt(index + 2), 16);
                if (high < 0 || low < 0) {
                    return null;
                }
                bytes.write(high * 16 + low);
                index += 2;
            } else {
                byte[] encoded = String.valueOf(character).getBytes(StandardCharsets.UTF_8);
                bytes.write(encoded, 0, encoded.length);
            }
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    /**
     * Fetch metadata: a request a page MAKES (fetch, script, image, WebSocket, form POST) must come from the
     * preview itself ("same-origin") or the user ("none"). Every *.preview.localhost host is "same-site" with every
     * other one, so same-site is refused too. Top-level GET/HEAD navigations are allowed from anywhere (the open link
     * comes from SecureDev's own page). Browsers without fetch metadata send no header: allowed.
     */
    static boolean isAllowedFetchSite(String method, String secFetchSite, String secFetchMode) {
        if (secFetchSite == null) {
            return true;
        }
        String site = secFetchSite.trim().toLowerCase(Locale.ROOT);
        if (site.equals("same-origin") || site.equals("none")) {
            return true;
        }
        boolean navigation = secFetchMode != null && secFetchMode.trim().equalsIgnoreCase("navigate");
        return navigation && ("GET".equals(method) || "HEAD".equals(method));
    }
}
