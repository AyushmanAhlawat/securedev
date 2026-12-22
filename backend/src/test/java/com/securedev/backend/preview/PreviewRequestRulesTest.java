package com.securedev.backend.preview;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Feature I4: blocked source-exposure paths (every encoded form) and fetch-metadata rules. */
class PreviewRequestRulesTest {

    @Test
    void sourceExposurePathsAreBlockedInEveryForm() {
        for (String blocked : new String[] {
                "/@fs/etc/passwd", "/@FS/workspace/backend/.env", "/%40fs/etc/passwd",
                "/.git/config", "/src/.git/HEAD", "/.GIT/config", "/%2egit/config", "/%252egit/config", "/.git;x=1/config",
                "/.env", "/.env.local", "/frontend/.env.production", "/%2Eenv", "/.securedev/services.yaml",
                "/node_modules/.cache/vite/deps.json", "/a/../.env", "/a/..%2f..%2fetc", "/..",
                "/__securedev/generation", "/__securedev", "/x%00y", "/a\\.git\\config", "/bad%zz", "/bad%2", "relative"}) {
            assertTrue(PreviewRequestRules.isBlockedPath(blocked), blocked);
        }
    }

    @Test
    void ordinaryAppPathsAreForwarded() {
        for (String allowed : new String[] {
                "/", "/index.html", "/src/main.tsx", "/@vite/client", "/@react-refresh", "/node_modules/.vite/deps/react.js",
                "/api/users/42", "/assets/logo%20big.png", "/environment", "/.well-known/security.txt", "/a+b",
                "/_next/webpack-hmr", "/fs/readme"}) {
            assertFalse(PreviewRequestRules.isBlockedPath(allowed), allowed);
        }
    }

    @Test
    void onlyThePreviewItselfOrTheUserMayMakeRequests() {
        // Requests a page makes (fetch, script, WebSocket): same-origin or none only. same-site is refused:
        // every *.preview.localhost host is same-site with every other one.
        assertTrue(PreviewRequestRules.isAllowedFetchSite("GET", "same-origin", "cors"));
        assertTrue(PreviewRequestRules.isAllowedFetchSite("POST", "same-origin", "cors"));
        assertTrue(PreviewRequestRules.isAllowedFetchSite("GET", "none", "navigate"));
        assertTrue(PreviewRequestRules.isAllowedFetchSite("GET", null, null), "no fetch metadata (curl, old browsers)");
        assertFalse(PreviewRequestRules.isAllowedFetchSite("GET", "same-site", "cors"));
        assertFalse(PreviewRequestRules.isAllowedFetchSite("GET", "same-site", "websocket"));
        assertFalse(PreviewRequestRules.isAllowedFetchSite("GET", "cross-site", "no-cors"));
        assertFalse(PreviewRequestRules.isAllowedFetchSite("POST", "cross-site", "cors"));
        // Top-level navigations: GET/HEAD from anywhere (SecureDev's own page opens the preview); never a POST.
        assertTrue(PreviewRequestRules.isAllowedFetchSite("GET", "cross-site", "navigate"));
        assertTrue(PreviewRequestRules.isAllowedFetchSite("HEAD", "same-site", "navigate"));
        assertFalse(PreviewRequestRules.isAllowedFetchSite("POST", "same-site", "navigate"));
        assertFalse(PreviewRequestRules.isAllowedFetchSite("POST", "cross-site", "navigate"));
    }
}
