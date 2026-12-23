package com.securedev.backend.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Feature O2: sign-in settings.
 *
 * @param totpKey               base64 of 32 random bytes (env SECUREDEV_TOTP_KEY): encrypts TOTP secrets and keys the
 *                              hashes of codes and tokens; checked at start-up, never logged
 * @param frontendBaseUrl       where emailed links point (e.g. the reset-password page)
 * @param sessionAbsoluteLifetime a session ends after this even while in use (idle: server.servlet.session.timeout)
 */
@ConfigurationProperties(prefix = "securedev.auth")
public record AuthProperties(
        String totpKey,
        String frontendBaseUrl,
        @DefaultValue("7d") Duration sessionAbsoluteLifetime,
        @DefaultValue("5m") Duration mfaTicketTimeToLive,
        @DefaultValue("10m") Duration emailCodeTimeToLive,
        @DefaultValue("60s") Duration emailCodeResendCooldown,
        @DefaultValue("5") int maxCodeAttempts,
        @DefaultValue("30m") Duration passwordResetTimeToLive,
        @DefaultValue("5") int lockoutAfterFailedLogins,
        @DefaultValue("15m") Duration lockoutDuration,
        @DefaultValue("20") int loginAttemptsPerMinutePerIp,
        @DefaultValue("30") int loginAttemptsPerMinutePerCompany
) {
}
