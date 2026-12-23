package com.securedev.backend.auth;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.Company;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.CompanyRepository;
import com.securedev.backend.email.EmailSender;
import com.securedev.backend.user.UserAccountRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;

/**
 * Feature O2: "forgot password" emails a link (token: keyed hash only, 30 minutes, single use). Asking always gets
 * the same answer (no hint whether the account exists). Using the link sets a new password and ends every session;
 * the next sign-in still needs the authenticator.
 */
@Service
public class PasswordResetService {

    static final String TOKEN_PURPOSE = "password-reset";
    static final String INVALID_LINK_MESSAGE = "This link is invalid or has expired. Ask for a new one.";
    private static final int TOKEN_BYTES = 32;
    private static final int REQUESTS_PER_MINUTE_PER_IP = 5;

    private final CompanyRepository companyRepository;
    private final UserAccountRepository userAccountRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final KeyedHasher keyedHasher;
    private final UserSessionService userSessionService;
    private final AuthRateLimiter authRateLimiter;
    private final EmailSender emailSender;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final AuthProperties authProperties;
    private final Clock clock;

    public PasswordResetService(CompanyRepository companyRepository, UserAccountRepository userAccountRepository,
                                PasswordResetTokenRepository passwordResetTokenRepository,
                                PasswordPolicy passwordPolicy, PasswordEncoder passwordEncoder,
                                KeyedHasher keyedHasher, UserSessionService userSessionService,
                                AuthRateLimiter authRateLimiter, EmailSender emailSender, AuditService auditService,
                                CompanyContext companyContext, AuthProperties authProperties) {
        this.companyRepository = companyRepository;
        this.userAccountRepository = userAccountRepository;
        this.passwordResetTokenRepository = passwordResetTokenRepository;
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.keyedHasher = keyedHasher;
        this.userSessionService = userSessionService;
        this.authRateLimiter = authRateLimiter;
        this.emailSender = emailSender;
        this.auditService = auditService;
        this.companyContext = companyContext;
        this.authProperties = authProperties;
        this.clock = Clock.systemUTC();
    }

    /** Always returns normally: the caller learns nothing about the account. */
    @Transactional
    public void requestReset(String slug, String email, HttpServletRequest request) {
        authRateLimiter.acquire("forgot-ip:" + request.getRemoteAddr(), REQUESTS_PER_MINUTE_PER_IP);
        String cleanSlug = slug == null ? "" : slug.strip().toLowerCase(Locale.ROOT);
        String cleanEmail = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        companyRepository.findBySlug(cleanSlug).filter(Company::isActive).ifPresent(company ->
                companyContext.runAs(company.getCompanyId(), () -> userAccountRepository
                        .findByCompanyIdAndEmailIgnoreCase(company.getCompanyId(), cleanEmail)
                        .filter(user -> user.getPasswordHash() != null && user.isActive())
                        .ifPresent(user -> {
                            Instant now = clock.instant();
                            String token = keyedHasher.newToken(TOKEN_BYTES);
                            passwordResetTokenRepository.save(new PasswordResetToken(company.getCompanyId(),
                                    user.getUserAccountId(), keyedHasher.hash(TOKEN_PURPOSE, token), now,
                                    now.plus(authProperties.passwordResetTimeToLive())));
                            emailSender.send(user.getEmail(), "Reset your SecureDev password",
                                    "Open this link to choose a new SecureDev password:\n\n"
                                            + authProperties.frontendBaseUrl() + "/reset-password?token=" + token
                                            + "\n\nIt works once, for " + authProperties.passwordResetTimeToLive()
                                            .toMinutes() + " minutes. If you did not ask for it, ignore this email.\n");
                            auditService.recordAuditEvent(AuditEventType.PASSWORD_RESET_REQUESTED,
                                    user.getUserAccountId(), null, null);
                        })));
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        PasswordResetToken resetToken = (token == null || token.isBlank() ? java.util.Optional.<PasswordResetToken>empty()
                : passwordResetTokenRepository.findByTokenHash(keyedHasher.hash(TOKEN_PURPOSE, token.strip())))
                .filter(candidate -> candidate.isUsableAt(clock.instant()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, INVALID_LINK_MESSAGE));
        passwordPolicy.requireAcceptable(newPassword);
        companyContext.runAs(resetToken.getCompanyId(), () -> {
            var user = userAccountRepository.findByCompanyIdAndUserAccountId(resetToken.getCompanyId(),
                    resetToken.getUserAccountId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, INVALID_LINK_MESSAGE));
            user.changePassword(passwordEncoder.encode(newPassword));
            resetToken.markUsed(clock.instant());
            auditService.recordAuditEvent(AuditEventType.PASSWORD_RESET, user.getUserAccountId(), null, null);
            userSessionService.revokeAll(user.getCompanyId(), user.getUserAccountId(), "password reset");
        });
    }
}
