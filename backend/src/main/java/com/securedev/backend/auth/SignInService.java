package com.securedev.backend.auth;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.MfaTicketStore.MfaTicket;
import com.securedev.backend.company.Company;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.CompanyRepository;
import com.securedev.backend.config.TooManyRequestsException;
import com.securedev.backend.email.EmailSender;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Feature O2 sign-in: company short name + email + password, then a second factor (authenticator code, or a backup:
 * an emailed code or a recovery code). Every first-step failure gives the same answer in the same time (the password
 * hash is always checked, a stand-in hash when there is no such account). 5 failures lock an account for 15 minutes.
 */
@Service
public class SignInService {

    static final String BAD_CREDENTIALS_MESSAGE = "Company, email or password is incorrect";
    static final String TICKET_EXPIRED_MESSAGE = "This sign-in step expired. Please sign in again.";
    static final String WRONG_CODE_MESSAGE = "The code is not correct";
    static final String EMAIL_CODE_PURPOSE = "login-email-code";
    private static final int MAX_EMAIL_CODES_PER_TICKET = 3;

    private final CompanyRepository companyRepository;
    private final UserAccountRepository userAccountRepository;
    private final RecoveryCodeRepository recoveryCodeRepository;
    private final PasswordEncoder passwordEncoder;
    private final SecretBox secretBox;
    private final KeyedHasher keyedHasher;
    private final MfaTicketStore mfaTicketStore;
    private final UserSessionService userSessionService;
    private final AuthRateLimiter authRateLimiter;
    private final EmailSender emailSender;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final AuthProperties authProperties;
    private final String standInPasswordHash;
    private final Clock clock;

    public SignInService(CompanyRepository companyRepository, UserAccountRepository userAccountRepository,
                         RecoveryCodeRepository recoveryCodeRepository, PasswordEncoder passwordEncoder,
                         SecretBox secretBox, KeyedHasher keyedHasher, MfaTicketStore mfaTicketStore,
                         UserSessionService userSessionService, AuthRateLimiter authRateLimiter,
                         EmailSender emailSender, AuditService auditService, CompanyContext companyContext,
                         AuthProperties authProperties) {
        this.companyRepository = companyRepository;
        this.userAccountRepository = userAccountRepository;
        this.recoveryCodeRepository = recoveryCodeRepository;
        this.passwordEncoder = passwordEncoder;
        this.secretBox = secretBox;
        this.keyedHasher = keyedHasher;
        this.mfaTicketStore = mfaTicketStore;
        this.userSessionService = userSessionService;
        this.authRateLimiter = authRateLimiter;
        this.emailSender = emailSender;
        this.auditService = auditService;
        this.companyContext = companyContext;
        this.authProperties = authProperties;
        // Checked when there is no account, so "no account" costs as much as "wrong password".
        this.standInPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
        this.clock = Clock.systemUTC();
    }

    /**
     * First step. A user without an authenticator yet gets an enrolment-only ticket and an email code to the account's
     * address (O2-G2): the password alone never allows setting up an authenticator.
     */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public SignInStartResponse start(String slug, String email, String password, HttpServletRequest request) {
        String cleanSlug = slug == null ? "" : slug.strip().toLowerCase(Locale.ROOT);
        String cleanEmail = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        authRateLimiter.acquire("login-ip:" + request.getRemoteAddr(), authProperties.loginAttemptsPerMinutePerIp());
        authRateLimiter.acquire("login-company:" + cleanSlug, authProperties.loginAttemptsPerMinutePerCompany());
        Instant now = clock.instant();

        Optional<Company> company = companyRepository.findBySlug(cleanSlug).filter(Company::isActive);
        Optional<UserAccount> user = company.flatMap(found ->
                userAccountRepository.findByCompanyIdAndEmailIgnoreCase(found.getCompanyId(), cleanEmail)
                        .filter(UserAccount::isActive)); // Feature O3: removed members cannot sign in
        String passwordHash = user.map(UserAccount::getPasswordHash).orElse(null);
        boolean passwordMatches = passwordEncoder.matches(password == null ? "" : password,
                passwordHash != null ? passwordHash : standInPasswordHash) && passwordHash != null;

        if (user.isEmpty()) {
            company.ifPresentOrElse(
                    found -> companyContext.runAs(found.getCompanyId(), () -> auditService.recordAuditEvent(
                            AuditEventType.LOGIN_FAILED, null, null, "password (no such account)")),
                    () -> auditService.recordSystemAuditEvent(AuditEventType.LOGIN_FAILED, "password (no such company)"));
            throw badCredentials();
        }
        UserAccount account = user.get();
        if (account.isLockedAt(now) || !passwordMatches) {
            companyContext.runAs(account.getCompanyId(), () -> recordFailedPassword(account, now));
            throw badCredentials();
        }
        if (!account.hasConfirmedTotp()) {
            String enrolmentTicket = mfaTicketStore.issue(account.getCompanyId(), account.getUserAccountId(), true);
            sendEmailCode(enrolmentTicket);
            return new SignInStartResponse(enrolmentTicket, true);
        }
        return new SignInStartResponse(mfaTicketStore.issue(account.getCompanyId(), account.getUserAccountId(), false),
                false);
    }

    /** Backup: email a 6-digit code for this ticket (60 s apart, at most 3 per ticket). */
    public void sendEmailCode(String ticket) {
        MfaTicket mfaTicket = mfaTicketStore.find(ticket)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, TICKET_EXPIRED_MESSAGE));
        Instant now = clock.instant();
        if (mfaTicket.emailCodesSent() >= MAX_EMAIL_CODES_PER_TICKET || (mfaTicket.emailCodeSentAt() != null
                && now.isBefore(mfaTicket.emailCodeSentAt().plus(authProperties.emailCodeResendCooldown())))) {
            throw new TooManyRequestsException(
                    "Please wait a minute before asking for a new code.", authProperties.emailCodeResendCooldown());
        }
        companyContext.runAs(mfaTicket.companyId(), () -> {
            UserAccount account = userAccountRepository.findByCompanyIdAndUserAccountId(mfaTicket.companyId(),
                    mfaTicket.userAccountId()).orElseThrow(() ->
                    new ResponseStatusException(HttpStatus.UNAUTHORIZED, TICKET_EXPIRED_MESSAGE));
            String code = keyedHasher.newNumericCode();
            mfaTicket.setEmailCode(keyedHasher.hash(EMAIL_CODE_PURPOSE, code), now,
                    now.plus(authProperties.emailCodeTimeToLive()));
            emailSender.send(account.getEmail(), "Your SecureDev sign-in code",
                    "Your SecureDev sign-in code is " + code + "\n\nUse it only if you are signing in right now. "
                            + "If you did not try to sign in, change your password.\n");
            auditService.recordAuditEvent(AuditEventType.LOGIN_EMAIL_CODE_SENT, account.getUserAccountId(), null, null);
        });
    }

    /** Second step: exactly one of the three codes. Success: the ticket is used up and the user is signed in. */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void complete(String ticket, String totp, String emailCode, String recoveryCode, HttpServletRequest request) {
        int given = (totp != null ? 1 : 0) + (emailCode != null ? 1 : 0) + (recoveryCode != null ? 1 : 0);
        if (given != 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Send one code: totp, emailCode or recoveryCode");
        }
        MfaTicket mfaTicket = mfaTicketStore.find(ticket).filter(found -> !found.enrolmentOnly())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, TICKET_EXPIRED_MESSAGE));
        companyContext.runAs(mfaTicket.companyId(), () -> {
            UserAccount account = userAccountRepository.findByCompanyIdAndUserAccountId(mfaTicket.companyId(),
                    mfaTicket.userAccountId()).filter(UserAccount::hasConfirmedTotp).filter(UserAccount::isActive)
                    .orElse(null);
            Instant now = clock.instant();
            if (account == null || account.isLockedAt(now)) {
                mfaTicketStore.consume(ticket);
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, TICKET_EXPIRED_MESSAGE);
            }
            String method = totp != null ? "totp" : emailCode != null ? "email code" : "recovery code";
            if (!secondFactorMatches(account, mfaTicket, totp, emailCode, recoveryCode, now)) {
                auditService.recordAuditEvent(AuditEventType.LOGIN_FAILED, account.getUserAccountId(), null,
                        "code (" + method + ")");
                if (mfaTicket.recordFailedAttempt() >= authProperties.maxCodeAttempts()) {
                    mfaTicketStore.consume(ticket);
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, TICKET_EXPIRED_MESSAGE);
                }
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, WRONG_CODE_MESSAGE);
            }
            if (!mfaTicketStore.consume(ticket)) { // J3: a parallel request used it first
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, TICKET_EXPIRED_MESSAGE);
            }
            account.recordSignIn(now);
            userSessionService.start(account, SignInMethod.PASSWORD, request);
            auditService.recordAuditEvent(AuditEventType.LOGIN_SUCCEEDED, account.getUserAccountId(), null,
                    "method: " + method);
            if (emailCode != null) {
                auditService.recordAuditEvent(AuditEventType.BACKUP_EMAIL_CODE_USED, account.getUserAccountId(), null,
                        null);
                emailSender.send(account.getEmail(), "Your SecureDev backup sign-in code was used",
                        "Someone signed in to your SecureDev account with a code sent to this email.\n\nIf this was "
                                + "not you, change your password and sign out your other sessions.\n");
            }
        });
    }

    /**
     * O2-G2: the emailed code for an enrolment-only ticket. Right: the browser may set up an authenticator (not signed
     * in yet). Same rules as the sign-in email code: 5 tries per ticket, single use.
     */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void allowAuthenticatorSetup(String ticket, String emailCode, HttpServletRequest request) {
        MfaTicket mfaTicket = mfaTicketStore.find(ticket).filter(MfaTicket::enrolmentOnly)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, TICKET_EXPIRED_MESSAGE));
        companyContext.runAs(mfaTicket.companyId(), () -> {
            UserAccount account = userAccountRepository.findByCompanyIdAndUserAccountId(mfaTicket.companyId(),
                    mfaTicket.userAccountId()).filter(found -> !found.hasConfirmedTotp()).filter(UserAccount::isActive)
                    .orElse(null);
            Instant now = clock.instant();
            if (account == null || account.isLockedAt(now)) {
                mfaTicketStore.consume(ticket);
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, TICKET_EXPIRED_MESSAGE);
            }
            if (emailCode == null || !keyedHasher.matches(EMAIL_CODE_PURPOSE, emailCode.strip(),
                    mfaTicket.emailCodeHashValidAt(now))) {
                auditService.recordAuditEvent(AuditEventType.LOGIN_FAILED, account.getUserAccountId(), null,
                        "code (enrolment email code)");
                if (mfaTicket.recordFailedAttempt() >= authProperties.maxCodeAttempts()) {
                    mfaTicketStore.consume(ticket);
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, TICKET_EXPIRED_MESSAGE);
                }
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, WRONG_CODE_MESSAGE);
            }
            if (!mfaTicketStore.consume(ticket)) { // J3: a parallel request used it first
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, TICKET_EXPIRED_MESSAGE);
            }
            HttpSession oldSession = request.getSession(false);
            if (oldSession != null) {
                oldSession.invalidate();
            }
            request.getSession(true).setAttribute(UserSessionService.ENROLMENT_KEY,
                    new AuthenticatorEnrolment(account.getCompanyId(), account.getUserAccountId()));
            auditService.recordAuditEvent(AuditEventType.ENROLMENT_EMAIL_CODE_USED, account.getUserAccountId(), null,
                    null);
        });
    }

    private boolean secondFactorMatches(UserAccount account, MfaTicket mfaTicket, String totp, String emailCode,
                                        String recoveryCode, Instant now) {
        if (totp != null) {
            OptionalLong usedStep = Totp.verify(secretBox.decrypt(account.getTotpSecretEncrypted()), totp.strip(), now,
                    account.getTotpLastUsedStep());
            usedStep.ifPresent(account::recordTotpUse);
            return usedStep.isPresent();
        }
        if (emailCode != null) {
            return keyedHasher.matches(EMAIL_CODE_PURPOSE, emailCode.strip(), mfaTicket.emailCodeHashValidAt(now));
        }
        String normalized = recoveryCode.strip().toLowerCase(Locale.ROOT).replace(" ", "");
        List<RecoveryCode> unused = recoveryCodeRepository.findAllByCompanyIdAndUserAccountIdAndUsedAtIsNull(
                account.getCompanyId(), account.getUserAccountId());
        Optional<RecoveryCode> matched = unused.stream().filter(candidate -> keyedHasher.matches(
                TotpEnrolmentService.RECOVERY_CODE_PURPOSE, normalized, candidate.getCodeHash())).findFirst();
        matched.ifPresent(used -> {
            used.markUsed(now);
            auditService.recordAuditEvent(AuditEventType.RECOVERY_CODE_USED, account.getUserAccountId(), null,
                    (unused.size() - 1) + " left");
        });
        return matched.isPresent();
    }

    private void recordFailedPassword(UserAccount account, Instant now) {
        boolean lockedNow = !account.isLockedAt(now) && account.recordFailedSignIn(
                authProperties.lockoutAfterFailedLogins(), now.plus(authProperties.lockoutDuration()));
        auditService.recordAuditEvent(AuditEventType.LOGIN_FAILED, account.getUserAccountId(), null, "password");
        if (lockedNow) {
            auditService.recordAuditEvent(AuditEventType.ACCOUNT_LOCKED, account.getUserAccountId(), null,
                    authProperties.lockoutDuration().toMinutes() + " min");
        }
    }

    private static ResponseStatusException badCredentials() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, BAD_CREDENTIALS_MESSAGE);
    }

    /**
     * ticket: for the second step; authenticatorSetupRequired: the ticket is enrolment-only and a code was emailed —
     * confirm it (POST /login/enrolment-code), then set up the authenticator.
     */
    public record SignInStartResponse(String ticket, boolean authenticatorSetupRequired) {
        @Override
        public String toString() {
            return "SignInStartResponse[ticket hidden]";
        }
    }
}
