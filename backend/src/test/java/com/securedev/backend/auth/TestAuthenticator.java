package com.securedev.backend.auth;

import java.net.URI;
import java.time.Instant;

/** Tests outside this package: the current code of an authenticator set up from an otpauth:// URI. */
public final class TestAuthenticator {

    private TestAuthenticator() {
    }

    public static String currentCode(String otpauthUri) {
        return codeAt(otpauthUri, 0);
    }

    /** The code |offset| 30-second steps from now (a step already used is refused: no code is accepted twice). */
    public static String codeAt(String otpauthUri, int offset) {
        for (String parameter : URI.create(otpauthUri).getRawQuery().split("&")) {
            if (parameter.startsWith("secret=")) {
                return Totp.codeAt(Base32.decode(parameter.substring("secret=".length())), Totp.stepAt(Instant.now()) + offset);
            }
        }
        throw new AssertionError("no secret in the otpauth URI");
    }

    /** The code of a raw secret, |offset| 30-second steps from now (-1, 0 or 1 are accepted by the server). */
    public static String codeAt(byte[] secret, int offset) {
        return Totp.codeAt(secret, Totp.stepAt(Instant.now()) + offset);
    }
}
