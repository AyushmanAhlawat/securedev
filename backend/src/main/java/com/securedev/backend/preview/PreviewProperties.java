package com.securedev.backend.preview;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Feature I4 app preview, from {@code securedev.preview.*}. Previews are served on their OWN listener and origin
 * ({@code http://<previewId>.<hostSuffix>:<publicPort>}), never on the API origin.
 *
 * @param listenerPort          port of the preview listener (0 = random, tests); never the API port
 * @param listenerAddress       address it binds to (127.0.0.1 locally)
 * @param hostSuffix            preview hosts are {@code <previewId>.<hostSuffix>} (browsers resolve *.localhost)
 * @param publicScheme          scheme in preview URLs (https in production, J)
 * @param publicPort            port in preview URLs (0 = the listener's actual port; 80/443 are left out)
 * @param secureCookie          adds Secure to the preview cookie (production, https)
 * @param ticketTimeToLive      an open ticket must be used within this time (and only once)
 * @param cookieMaxAge          the preview cookie's lifetime
 * @param maxPreviewsPerWorkspace open previews per workspace
 * @param maxRequestBodyBytes   largest forwarded request body
 * @param upstreamTimeout       time the dev server has to answer
 * @param websocketIdleTimeout  a preview WebSocket (HMR) with no traffic for this long is closed
 * @param requestsPerSecond     steady request rate per preview
 * @param requestBurst          extra requests a preview may make at once (a dev page loads hundreds of modules)
 * @param highVolumeBytes       PREVIEW_HIGH_VOLUME when one preview serves more than this in highVolumeWindow
 * @param highVolumeWindow      the window for highVolumeBytes
 * @param gatewayEnabled        false: previews open but are never forwarded (tests without Docker)
 * @param gatewayImage          the preview gateway image (docker/preview-gateway)
 * @param gatewayRole           its role; the container is "securedev-&lt;role&gt;" (tests use their own)
 * @param gatewayEdgeNetwork    the network its published port arrives on
 * @param gatewayStorageRootDirectory folder for its config (key + allowed targets), mounted read-only
 */
@ConfigurationProperties(prefix = "securedev.preview")
public record PreviewProperties(
        @DefaultValue("8081") int listenerPort,
        @DefaultValue("127.0.0.1") String listenerAddress,
        @DefaultValue("preview.localhost") String hostSuffix,
        @DefaultValue("http") String publicScheme,
        @DefaultValue("8081") int publicPort,
        @DefaultValue("false") boolean secureCookie,
        @DefaultValue("30s") Duration ticketTimeToLive,
        @DefaultValue("8h") Duration cookieMaxAge,
        @DefaultValue("3") int maxPreviewsPerWorkspace,
        @DefaultValue("10485760") long maxRequestBodyBytes,
        @DefaultValue("60s") Duration upstreamTimeout,
        @DefaultValue("30m") Duration websocketIdleTimeout,
        @DefaultValue("200") int requestsPerSecond,
        @DefaultValue("1000") int requestBurst,
        @DefaultValue("52428800") long highVolumeBytes,
        @DefaultValue("10m") Duration highVolumeWindow,
        @DefaultValue("false") boolean gatewayEnabled,
        @DefaultValue("securedev-preview-gateway:1") String gatewayImage,
        @DefaultValue("preview-gateway") String gatewayRole,
        @DefaultValue("securedev-preview-edge") String gatewayEdgeNetwork,
        @DefaultValue("preview-gateway") String gatewayStorageRootDirectory,
        @DefaultValue("1.0") double gatewayCpuLimit,
        @DefaultValue("268435456") long gatewayMemoryBytes,
        @DefaultValue("256") long gatewayPidsLimit
) {
    private static final Pattern HOST_SUFFIX = Pattern.compile("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$");

    public PreviewProperties {
        hostSuffix = hostSuffix == null ? "" : hostSuffix.toLowerCase(Locale.ROOT);
        if (!HOST_SUFFIX.matcher(hostSuffix).matches()) {
            throw new IllegalArgumentException("securedev.preview.host-suffix must be a host name like preview.localhost");
        }
        if (!"http".equals(publicScheme) && !"https".equals(publicScheme)) {
            throw new IllegalArgumentException("securedev.preview.public-scheme must be http or https");
        }
        if (listenerPort < 0 || listenerPort > 65535 || publicPort < 0 || publicPort > 65535) {
            throw new IllegalArgumentException("securedev.preview ports must be 0-65535");
        }
        if (maxPreviewsPerWorkspace < 1 || requestsPerSecond < 1 || requestBurst < 1 || maxRequestBodyBytes < 1) {
            throw new IllegalArgumentException("securedev.preview limits must be positive");
        }
    }
}
