package com.securedev.backend.preview;

import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Preview host names and URLs: {@code <previewId>.<hostSuffix>}; the id is 20 base32 characters (100 bits). */
@Component
public class PreviewOrigins {

    /** Path on the preview origin that exchanges a one-time ticket for the preview cookie. */
    public static final String OPEN_PATH = "/__securedev/preview-open";
    static final Pattern PREVIEW_ID = Pattern.compile("^[a-z2-7]{20}$");

    private final PreviewProperties previewProperties;
    private final PreviewListener previewListener;

    public PreviewOrigins(PreviewProperties previewProperties, PreviewListener previewListener) {
        this.previewProperties = previewProperties;
        this.previewListener = previewListener;
    }

    /** The preview id of a preview host name, if it is one. */
    public Optional<String> previewIdOf(String hostName) {
        if (hostName == null) {
            return Optional.empty();
        }
        String lowerCaseHost = hostName.toLowerCase(Locale.ROOT);
        String suffix = "." + previewProperties.hostSuffix();
        if (!lowerCaseHost.endsWith(suffix)) {
            return Optional.empty();
        }
        String label = lowerCaseHost.substring(0, lowerCaseHost.length() - suffix.length());
        return PREVIEW_ID.matcher(label).matches() ? Optional.of(label) : Optional.empty();
    }

    /** Any host under the preview suffix (or the suffix itself): never served by the API listener. */
    public boolean isPreviewHost(String hostName) {
        if (hostName == null) {
            return false;
        }
        String lowerCaseHost = hostName.toLowerCase(Locale.ROOT);
        return lowerCaseHost.equals(previewProperties.hostSuffix())
                || lowerCaseHost.endsWith("." + previewProperties.hostSuffix());
    }

    public String originOf(String previewId) {
        int publicPort = previewProperties.publicPort() == 0 ? previewListener.port() : previewProperties.publicPort();
        boolean defaultPort = ("http".equals(previewProperties.publicScheme()) && publicPort == 80)
                || ("https".equals(previewProperties.publicScheme()) && publicPort == 443);
        return previewProperties.publicScheme() + "://" + previewId + "." + previewProperties.hostSuffix()
                + (defaultPort ? "" : ":" + publicPort);
    }

    /** The URL the browser opens once; the ticket is URL-safe base64. */
    public String openUrlOf(String previewId, String ticket) {
        return originOf(previewId) + OPEN_PATH + "?ticket=" + ticket;
    }
}
