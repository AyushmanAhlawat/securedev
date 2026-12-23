package com.securedev.backend.githubapp;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Feature O4: start-up fails clearly without the GitHub App's own client (and never shows the values). */
class GithubAppPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(GithubAppProperties.class)
    static class PropertiesOnly {
    }

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesOnly.class)
            .withPropertyValues("github.app.app-id=1", "github.app.slug=securedev-test-app",
                    "github.app.client-secret=app-secret-value");

    @Test
    void aGithubAppClientIdStarts() {
        contextRunner.withPropertyValues("github.app.client-id=Iv23liExample").run(context -> {
            assertNull(context.getStartupFailure());
            assertFalse(context.getBean(GithubAppProperties.class).toString().contains("app-secret-value"));
        });
    }

    @Test
    void aMissingClientIdStopsStartUpWithAClearMessage() {
        contextRunner.run(context -> assertFailure(context.getStartupFailure(), "GITHUB_APP_CLIENT_ID is missing"));
        contextRunner.withPropertyValues("github.app.client-id=").run(context ->
                assertFailure(context.getStartupFailure(), "GITHUB_APP_CLIENT_ID is missing"));
    }

    @Test
    void theLegacyOauthAppsClientIdIsRefusedWithoutBeingShown() {
        contextRunner.withPropertyValues("github.app.client-id=Ov23liLegacyExample").run(context -> {
            assertFailure(context.getStartupFailure(), "it starts with \"Iv\"");
            assertFalse(messagesOf(context.getStartupFailure()).contains("Ov23liLegacyExample"));
        });
    }

    @Test
    void aMissingClientSecretStopsStartUp() {
        new ApplicationContextRunner().withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues("github.app.client-id=Iv23liExample")
                .run(context -> assertFailure(context.getStartupFailure(), "GITHUB_APP_CLIENT_SECRET is missing"));
    }

    private static void assertFailure(Throwable failure, String expected) {
        assertTrue(failure != null, "start-up must fail");
        assertTrue(messagesOf(failure).contains(expected), "start-up message names the setting");
    }

    private static String messagesOf(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }
}
