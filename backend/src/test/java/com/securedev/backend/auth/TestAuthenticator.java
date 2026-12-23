package com.securedev.backend.auth;

import java.net.URI;
import java.time.Instant;

/** Tests outside this package: the current code of an authenticator set up from an otpauth:// URI. */
public final class TestAuthenticator {

    private TestAuthenticator() {
    }

    public static String currentCode(String otpauthUri) {
        for (String parameter : URI.create(otpauthUri).getRawQuery().split("&")) {
            if (parameter.startsWith("secret=")) {
                return Totp.codeAt(Base32.decode(parameter.substring("secret=".length())), Totp.stepAt(Instant.now()));
            }
        }
        throw new AssertionError("no secret in the otpauth URI");
    }
}
