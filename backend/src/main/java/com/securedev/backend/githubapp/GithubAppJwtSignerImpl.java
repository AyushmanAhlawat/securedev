package com.securedev.backend.githubapp;

import io.jsonwebtoken.Jwts;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

@Service
public class GithubAppJwtSignerImpl implements GithubAppJwtSigner {

    /** Issued slightly in the past so small clock differences with GitHub don't fail. */
    private static final Duration GITHUB_APP_JWT_CLOCK_SKEW = Duration.ofSeconds(60);
    /** GitHub allows at most 10 minutes. */
    private static final Duration GITHUB_APP_JWT_LIFETIME = Duration.ofMinutes(9);

    private final GithubAppProperties githubAppProperties;

    /** Loaded once on first use (not at startup, so tests with a dummy path still start). */
    private volatile PrivateKey githubAppPrivateKey;

    public GithubAppJwtSignerImpl(GithubAppProperties githubAppProperties) {
        this.githubAppProperties = githubAppProperties;
    }

    @Override
    public String createGithubAppJwt() {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(String.valueOf(githubAppProperties.appId()))
                .issuedAt(Date.from(now.minus(GITHUB_APP_JWT_CLOCK_SKEW)))
                .expiration(Date.from(now.plus(GITHUB_APP_JWT_LIFETIME)))
                .signWith(getGithubAppPrivateKey(), Jwts.SIG.RS256)
                .compact();
    }

    private PrivateKey getGithubAppPrivateKey() {
        PrivateKey loadedPrivateKey = githubAppPrivateKey;
        if (loadedPrivateKey == null) {
            synchronized (this) {
                if (githubAppPrivateKey == null) {
                    githubAppPrivateKey = loadGithubAppPrivateKey();
                }
                loadedPrivateKey = githubAppPrivateKey;
            }
        }
        return loadedPrivateKey;
    }

    private PrivateKey loadGithubAppPrivateKey() {
        try {
            String pemText = Files.readString(Path.of(githubAppProperties.privateKeyPath()));
            boolean isPkcs1Key = pemText.contains("BEGIN RSA PRIVATE KEY");
            String base64Body = pemText
                    .replaceAll("-----BEGIN [A-Z ]+-----", "")
                    .replaceAll("-----END [A-Z ]+-----", "")
                    .replaceAll("\\s", "");
            byte[] keyBytes = Base64.getDecoder().decode(base64Body);
            byte[] pkcs8KeyBytes = isPkcs1Key ? wrapPkcs1InPkcs8(keyBytes) : keyBytes;
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8KeyBytes));
        } catch (IOException | GeneralSecurityException | IllegalArgumentException loadFailure) {
            // Never include key contents in the message.
            throw new IllegalStateException("Could not load the GitHub App private key from GITHUB_APP_PRIVATE_KEY_PATH");
        }
    }

    /**
     * GitHub downloads keys in PKCS#1 format ("BEGIN RSA PRIVATE KEY"), but Java reads PKCS#8.
     * This adds the small standard PKCS#8 header around the PKCS#1 bytes.
     */
    private static byte[] wrapPkcs1InPkcs8(byte[] pkcs1KeyBytes) {
        int pkcs1Length = pkcs1KeyBytes.length;
        int totalLength = pkcs1Length + 22;
        byte[] pkcs8Header = {
                0x30, (byte) 0x82, (byte) (totalLength >> 8), (byte) totalLength,
                0x02, 0x01, 0x00,
                0x30, 0x0D, 0x06, 0x09, 0x2A, (byte) 0x86, 0x48, (byte) 0x86,
                (byte) 0xF7, 0x0D, 0x01, 0x01, 0x01, 0x05, 0x00,
                0x04, (byte) 0x82, (byte) (pkcs1Length >> 8), (byte) pkcs1Length
        };
        byte[] pkcs8KeyBytes = new byte[pkcs8Header.length + pkcs1Length];
        System.arraycopy(pkcs8Header, 0, pkcs8KeyBytes, 0, pkcs8Header.length);
        System.arraycopy(pkcs1KeyBytes, 0, pkcs8KeyBytes, pkcs8Header.length, pkcs1Length);
        return pkcs8KeyBytes;
    }
}