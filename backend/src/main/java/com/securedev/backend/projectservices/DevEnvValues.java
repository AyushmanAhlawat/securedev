package com.securedev.backend.projectservices;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Env values must be DEV values: anything that looks like a real secret is refused (decision 4). Checks
 * known token formats, private keys, cloud credentials, credentials in URLs for non-local hosts, and long random
 * strings. Never logs or returns the value itself.
 */
public final class DevEnvValues {

    static final String SECRET_HINT = "looks like a real secret; use a dev-only value (e.g. a local password like \"dev\")";

    private static final List<Pattern> KNOWN_SECRET_FORMATS = List.of(
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
            Pattern.compile("\\b(AKIA|ASIA|AGPA|AIDA|AROA)[0-9A-Z]{16}\\b"),            // AWS access key ids
            Pattern.compile("(?i)aws_secret_access_key"),
            Pattern.compile("\\bgh[pousr]_[A-Za-z0-9]{30,}\\b"),                         // GitHub tokens
            Pattern.compile("\\bgithub_pat_[A-Za-z0-9_]{40,}\\b"),
            Pattern.compile("\\bglpat-[A-Za-z0-9_-]{20,}\\b"),                           // GitLab
            Pattern.compile("\\bxox[abprs]-[A-Za-z0-9-]{10,}\\b"),                      // Slack
            Pattern.compile("\\b(sk|rk)_live_[A-Za-z0-9]{16,}\\b"),                     // Stripe live keys
            Pattern.compile("\\bsk-(proj-|ant-)?[A-Za-z0-9_-]{32,}\\b"),                // OpenAI / Anthropic style
            Pattern.compile("\\bAIza[0-9A-Za-z_-]{35}\\b"),                              // Google API keys
            Pattern.compile("\"private_key\"\\s*:"),                                     // service account JSON
            Pattern.compile("\\beyJ[A-Za-z0-9_-]{10,}\\.eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}"), // JWTs
            Pattern.compile("(?i)AccountKey=[A-Za-z0-9+/=]{40,}"),                        // Azure storage
            Pattern.compile("\\bSG\\.[A-Za-z0-9_-]{16,}\\.[A-Za-z0-9_-]{16,}\\b"));         // SendGrid
    private static final Pattern RANDOM_LOOKING_TOKEN = Pattern.compile("[A-Za-z0-9+/=_-]{32,}");
    private static final List<String> LOCAL_HOSTS = List.of("localhost", "127.0.0.1", "::1", "[::1]", "0.0.0.0");

    private DevEnvValues() {
    }

    /** @return a reason when the value must be refused, else empty */
    public static Optional<String> refusalReason(String value) {
        for (Pattern knownSecretFormat : KNOWN_SECRET_FORMATS) {
            if (knownSecretFormat.matcher(value).find()) {
                return Optional.of(SECRET_HINT);
            }
        }
        if (hasCredentialsForRemoteHost(value)) {
            return Optional.of("has a password for a non-local host; dev values may only point at localhost services");
        }
        var randomLookingToken = RANDOM_LOOKING_TOKEN.matcher(value);
        while (randomLookingToken.find()) {
            if (looksRandom(randomLookingToken.group())) {
                return Optional.of(SECRET_HINT);
            }
        }
        return Optional.empty();
    }

    /** "scheme://user:password@host" where host is not localhost (dev services are always on localhost). */
    private static boolean hasCredentialsForRemoteHost(String value) {
        int schemeEnd = value.indexOf("://");
        if (schemeEnd < 1) {
            return false;
        }
        try {
            URI uri = URI.create(value.trim());
            String userInfo = uri.getRawUserInfo();
            if (userInfo == null || !userInfo.contains(":")) {
                return false;
            }
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            return !LOCAL_HOSTS.contains(host);
        } catch (IllegalArgumentException notAUri) {
            // mongodb+srv and multi-host URIs may not parse: decide on the authority by hand.
            String afterScheme = value.substring(schemeEnd + 3);
            int at = afterScheme.indexOf('@');
            if (at < 0 || !afterScheme.substring(0, at).contains(":")) {
                return false;
            }
            String hostPart = afterScheme.substring(at + 1).split("[/:?,]", 2)[0].toLowerCase(Locale.ROOT);
            return !LOCAL_HOSTS.contains(hostPart);
        }
    }

    /**
     * Long runs of letters AND digits with high character entropy, e.g. "q7Hk2...": real API keys and generated
     * passwords. Words, paths, versions and URLs with readable parts stay below the bar.
     */
    private static boolean looksRandom(String token) {
        boolean hasLetter = token.chars().anyMatch(Character::isLetter);
        boolean hasDigit = token.chars().anyMatch(Character::isDigit);
        if (!hasLetter || !hasDigit) {
            return false;
        }
        boolean hexOnly = token.chars().allMatch(character -> Character.digit(character, 16) >= 0);
        double entropyBitsPerCharacter = shannonEntropy(token);
        return hexOnly ? token.length() >= 32 && entropyBitsPerCharacter > 3.0 : entropyBitsPerCharacter > 4.0;
    }

    private static double shannonEntropy(String token) {
        int[] counts = new int[128];
        int counted = 0;
        for (char character : token.toCharArray()) {
            if (character < 128) {
                counts[character]++;
                counted++;
            }
        }
        double entropy = 0;
        for (int count : counts) {
            if (count > 0) {
                double probability = (double) count / counted;
                entropy -= probability * (Math.log(probability) / Math.log(2));
            }
        }
        return entropy;
    }
}
