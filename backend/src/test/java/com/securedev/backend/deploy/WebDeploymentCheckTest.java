package com.securedev.backend.deploy;

import com.securedev.backend.preview.PreviewProperties;
import com.securedev.backend.web.WebProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** J2.5: production refuses to start on any unsafe web setting; a correct production setup passes. */
class WebDeploymentCheckTest {

    private static final Map<String, String> GOOD = Map.of(
            "server.servlet.session.cookie.secure", "true",
            "server.address", "127.0.0.1",
            "securedev.auth.frontend-base-url", "https://app.example.com",
            "securedev.terminal.allowed-origins", "https://app.example.com",
            "github.webhook.secret", "a-webhook-secret-of-24ch",
            "securedev.instance.id", "prod");

    @Test
    void aCorrectProductionSetupPasses() {
        List<StartupCheck.Result> results = check(GOOD, web(true, "127.0.0.1"), preview("example-preview.net", "https", true, "127.0.0.1"),
                new DefaultListableBeanFactory()).run();
        assertEquals(8, results.size());
        assertTrue(results.stream().allMatch(result -> result.status() == StartupCheck.Status.PASS), results.toString());
    }

    @Test
    void everyUnsafeSettingFails() {
        assertFails(with("server.servlet.session.cookie.secure", "false"), web(true, "127.0.0.1"), goodPreview(), "cookies are not Secure");
        assertFails(GOOD, web(false, "127.0.0.1"), goodPreview(), "cookies are not Secure");
        assertFails(with("securedev.auth.frontend-base-url", "http://app.example.com"), web(true, "127.0.0.1"), goodPreview(), "https origins");
        assertFails(with("securedev.terminal.allowed-origins", "https://app.example.com,http://localhost:5173"),
                web(true, "127.0.0.1"), goodPreview(), "https origins");
        assertFails(GOOD, new WebProperties(List.of("https://*.example.com"), List.of("127.0.0.1"), true), goodPreview(), "https origins");
        assertFails(GOOD, web(true), goodPreview(), "no reverse proxy address");
        assertFails(with("server.address", "0.0.0.0"), web(true, "127.0.0.1"), goodPreview(), "must be 127.0.0.1");
        assertFails(GOOD, web(true, "127.0.0.1"), preview("example-preview.net", "https", true, "0.0.0.0"), "must be 127.0.0.1");
        assertFails(GOOD, web(true, "127.0.0.1"), preview("preview.example.com", "https", true, "127.0.0.1"), "previews need");
        assertFails(GOOD, web(true, "127.0.0.1"), preview("example.com", "https", true, "127.0.0.1"), "previews need");
        assertFails(GOOD, web(true, "127.0.0.1"), preview("example-preview.net", "http", true, "127.0.0.1"), "previews need");
        assertFails(GOOD, web(true, "127.0.0.1"), preview("example-preview.net", "https", false, "127.0.0.1"), "previews need");
        assertFails(with("github.webhook.secret", "short"), web(true, "127.0.0.1"), goodPreview(), "GITHUB_WEBHOOK_SECRET");
        assertFails(with("securedev.instance.id", "local"), web(true, "127.0.0.1"), goodPreview(), "SECUREDEV_INSTANCE_ID");
        assertFails(with("securedev.auth.legacy-github-signin", "true"), web(true, "127.0.0.1"), goodPreview(),
                "legacy GitHub sign-in is on");

        DefaultListableBeanFactory generatedPassword = new DefaultListableBeanFactory();
        generatedPassword.registerSingleton("users", new InMemoryUserDetailsManager());
        List<StartupCheck.Result> results = check(GOOD, web(true, "127.0.0.1"), goodPreview(), generatedPassword).run();
        assertTrue(results.stream().anyMatch(result -> result.status() == StartupCheck.Status.FAIL
                && result.message().contains("generated password")));
    }

    @Test
    void registrableDomainsAreComparedStrictly() {
        assertTrue(WebDeploymentCheck.sameRegistrableDomain("app.example.com", "preview.example.com"));
        assertTrue(WebDeploymentCheck.sameRegistrableDomain("app.example.com", ".EXAMPLE.com."));
        assertTrue(WebDeploymentCheck.sameRegistrableDomain("app.example.co.uk", "other.co.uk"), "refused: strict");
        assertFalse(WebDeploymentCheck.sameRegistrableDomain("app.example.com", "example-preview.net"));
        assertFalse(WebDeploymentCheck.sameRegistrableDomain("app.example.com", "example.net"));
        assertFalse(WebDeploymentCheck.isHttpsOrigin("https://app.example.com/path"));
        assertTrue(WebDeploymentCheck.isHttpsOrigin("https://app.example.com"));
    }

    private static void assertFails(Map<String, String> properties, WebProperties web, PreviewProperties preview, String reason) {
        List<StartupCheck.Result> results = check(properties, web, preview, new DefaultListableBeanFactory()).run();
        assertTrue(results.stream().anyMatch(result -> result.status() == StartupCheck.Status.FAIL
                && result.message().contains(reason)), reason + ": " + results);
        assertTrue(results.stream().noneMatch(result -> result.message().contains("a-webhook-secret")), "never a value");
    }

    private static WebDeploymentCheck check(Map<String, String> properties, WebProperties web, PreviewProperties preview,
                                            DefaultListableBeanFactory beanFactory) {
        MockEnvironment environment = new MockEnvironment();
        properties.forEach(environment::setProperty);
        return new WebDeploymentCheck(environment, web, preview, beanFactory);
    }

    private static Map<String, String> with(String key, String value) {
        Map<String, String> changed = new java.util.HashMap<>(GOOD);
        changed.put(key, value);
        return changed;
    }

    private static WebProperties web(boolean secureCookies, String... proxies) {
        return new WebProperties(List.of("https://app.example.com"), List.of(proxies), secureCookies);
    }

    private static PreviewProperties goodPreview() {
        return preview("example-preview.net", "https", true, "127.0.0.1");
    }

    private static PreviewProperties preview(String suffix, String scheme, boolean secureCookie, String listenerAddress) {
        return new Binder(new MapConfigurationPropertySource(Map.of(
                "securedev.preview.host-suffix", suffix, "securedev.preview.public-scheme", scheme,
                "securedev.preview.secure-cookie", String.valueOf(secureCookie),
                "securedev.preview.listener-address", listenerAddress)))
                .bindOrCreate("securedev.preview", PreviewProperties.class);
    }
}
