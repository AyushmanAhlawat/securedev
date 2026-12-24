package com.securedev.backend.deploy;

import com.securedev.backend.preview.PreviewProperties;
import com.securedev.backend.web.WebProperties;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.core.env.Environment;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * J2.5: production refuses to start unless the app is only reachable through its TLS proxy, with Secure cookies,
 * https origins, the proxy's address configured, previews on a separate registrable domain, real secrets and no
 * generated password. Each line names what to fix; values are never printed.
 */
@Component
public class WebDeploymentCheck implements StartupCheck {

    static final String NAME = "web";

    private final Environment environment;
    private final WebProperties webProperties;
    private final PreviewProperties previewProperties;
    private final ListableBeanFactory beanFactory;

    public WebDeploymentCheck(Environment environment, WebProperties webProperties, PreviewProperties previewProperties,
                              ListableBeanFactory beanFactory) {
        this.environment = environment;
        this.webProperties = webProperties;
        this.previewProperties = previewProperties;
        this.beanFactory = beanFactory;
    }

    @Override
    public int order() {
        return 70;
    }

    @Override
    public List<Result> run() {
        List<Result> results = new ArrayList<>();
        boolean sessionCookieSecure = environment.getProperty("server.servlet.session.cookie.secure", Boolean.class, false);
        results.add(sessionCookieSecure && webProperties.secureCookies()
                ? Result.pass(NAME, "SDSESSION and XSRF-TOKEN are Secure")
                : Result.fail(NAME, "cookies are not Secure (SECUREDEV_SECURE_COOKIES=true)"));

        String appUrl = environment.getProperty("securedev.auth.frontend-base-url", "");
        List<String> origins = new ArrayList<>(webProperties.allowedOrigins());
        origins.addAll(List.of(environment.getProperty("securedev.terminal.allowed-origins", String[].class, new String[0])));
        boolean httpsOnly = isHttpsOrigin(appUrl) && !origins.isEmpty() && origins.stream().allMatch(WebDeploymentCheck::isHttpsOrigin);
        results.add(httpsOnly ? Result.pass(NAME, "the app URL and every allowed origin are https")
                : Result.fail(NAME, "the app URL and the CORS/terminal origins must be exact https origins"));

        results.add(webProperties.trustedProxies().isEmpty()
                ? Result.fail(NAME, "no reverse proxy address (SECUREDEV_TRUSTED_PROXIES): every user would share one IP")
                : Result.pass(NAME, "client addresses come from the configured proxy only"));

        boolean loopbackOnly = isLoopback(environment.getProperty("server.address", ""))
                && isLoopback(previewProperties.listenerAddress());
        results.add(loopbackOnly ? Result.pass(NAME, "the app and preview listeners accept local connections only")
                : Result.fail(NAME, "server.address and the preview listener must be 127.0.0.1 (behind the proxy)"));

        String appHost = hostOf(appUrl);
        boolean previewsSeparate = "https".equals(previewProperties.publicScheme()) && previewProperties.secureCookie()
                && !appHost.isEmpty() && !sameRegistrableDomain(appHost, previewProperties.hostSuffix());
        results.add(previewsSeparate ? Result.pass(NAME, "previews use https on their own registrable domain")
                : Result.fail(NAME, "previews need https, the Secure cookie and a domain not under the app's domain"));

        String webhookSecret = environment.getProperty("github.webhook.secret", "");
        String instanceId = environment.getProperty("securedev.instance.id", "local");
        results.add(webhookSecret.length() >= 20 && !"local".equals(instanceId)
                ? Result.pass(NAME, "the webhook secret and instance id are set")
                : Result.fail(NAME, "set GITHUB_WEBHOOK_SECRET (20+ characters) and SECUREDEV_INSTANCE_ID"));

        results.add(environment.getProperty("securedev.auth.legacy-github-signin", Boolean.class, false)
                ? Result.fail(NAME, "the legacy GitHub sign-in is on (SECUREDEV_LEGACY_GITHUB_SIGNIN must be false)")
                : Result.pass(NAME, "the legacy GitHub sign-in is off"));
        results.add(beanFactory.getBeanNamesForType(UserDetailsService.class).length == 0
                ? Result.pass(NAME, "no generated password")
                : Result.fail(NAME, "a user store with a generated password is active"));
        return results;
    }

    static boolean isHttpsOrigin(String origin) {
        try {
            URI uri = URI.create(origin);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && !origin.contains("*")
                    && (uri.getPath() == null || uri.getPath().isEmpty() || "/".equals(uri.getPath()));
        } catch (IllegalArgumentException notAUri) {
            return false;
        }
    }

    static String hostOf(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException notAUri) {
            return "";
        }
    }

    /**
     * Strict on purpose: the last two labels of both names must differ (example.com vs example-preview.net). A
     * two-label public suffix (example.co.uk) is refused too: pick a preview domain with a different ending.
     */
    static boolean sameRegistrableDomain(String appHost, String previewSuffix) {
        String preview = previewSuffix.toLowerCase(Locale.ROOT).replaceAll("^\\.+|\\.+$", "");
        return lastLabels(appHost.toLowerCase(Locale.ROOT)).equals(lastLabels(preview));
    }

    private static String lastLabels(String host) {
        String[] labels = host.split("\\.");
        return labels.length < 2 ? host : labels[labels.length - 2] + "." + labels[labels.length - 1];
    }

    private static boolean isLoopback(String address) {
        if (address == null || address.isBlank() || !address.matches("^[0-9A-Fa-f.:]+$")) {
            return false;
        }
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        } catch (UnknownHostException notAnAddress) {
            return false;
        }
    }
}
