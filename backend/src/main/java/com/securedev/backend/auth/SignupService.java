package com.securedev.backend.auth;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.SignupRequests.CompanyDetailsRequest;
import com.securedev.backend.auth.SignupRequests.CompanyResponse;
import com.securedev.backend.auth.SignupRequests.SlugAvailabilityResponse;
import com.securedev.backend.company.Company;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.CompanyRepository;
import com.securedev.backend.config.TooManyRequestsException;
import com.securedev.backend.email.EmailSender;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Feature O2 sign-up: name + email + password → an email code → company details. The company is created with its
 * signer as the first OWNER, who then sets up an authenticator (TotpEnrolmentService) before the first sign-in.
 * Between the steps the browser's own session holds the sign-up id (never a request parameter).
 */
@Service
public class SignupService {

    static final String EMAIL_CODE_PURPOSE = "signup-email-code";
    static final String WRONG_CODE_MESSAGE = "The code is not correct";
    static final String CODE_EXPIRED_MESSAGE = "This code has expired or was tried too often. Request a new one.";
    static final String NO_SIGNUP_MESSAGE = "Your sign-up expired. Please start again.";
    static final String SLUG_TAKEN_MESSAGE = "This short name is taken";
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]+$");
    private static final int EMAIL_MAX = 254;
    private static final int NAME_MAX = 120;

    private final AccountSignupRepository accountSignupRepository;
    private final CompanyRepository companyRepository;
    private final UserAccountRepository userAccountRepository;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final KeyedHasher keyedHasher;
    private final CompanyDetailsRules companyDetailsRules;
    private final EmailSender emailSender;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final AuthProperties authProperties;
    private final Clock clock;

    public SignupService(AccountSignupRepository accountSignupRepository, CompanyRepository companyRepository,
                         UserAccountRepository userAccountRepository, PasswordPolicy passwordPolicy,
                         PasswordEncoder passwordEncoder, KeyedHasher keyedHasher,
                         CompanyDetailsRules companyDetailsRules, EmailSender emailSender, AuditService auditService,
                         CompanyContext companyContext, AuthProperties authProperties) {
        this.accountSignupRepository = accountSignupRepository;
        this.companyRepository = companyRepository;
        this.userAccountRepository = userAccountRepository;
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.keyedHasher = keyedHasher;
        this.companyDetailsRules = companyDetailsRules;
        this.emailSender = emailSender;
        this.auditService = auditService;
        this.companyContext = companyContext;
        this.authProperties = authProperties;
        this.clock = Clock.systemUTC();
    }

    @Transactional
    public void signUp(String name, String email, String password, HttpServletRequest request) {
        String cleanName = name == null ? "" : name.strip();
        if (cleanName.isEmpty() || cleanName.length() > NAME_MAX) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Your name must be 1 to 120 characters");
        }
        String cleanEmail = normalizeEmail(email);
        passwordPolicy.requireAcceptable(password);
        Instant now = clock.instant();
        AccountSignup accountSignup = accountSignupRepository.save(
                new AccountSignup(cleanName, cleanEmail, passwordEncoder.encode(password), now));
        sendCode(accountSignup, now);
        HttpSession oldSession = request.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate();
        }
        request.getSession(true).setAttribute(UserSessionService.SIGNUP_ID_KEY, accountSignup.getSignupId());
        auditService.recordSystemAuditEvent(AuditEventType.SIGNUP_STARTED, "signup #" + accountSignup.getSignupId());
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void verifyEmail(String code, HttpServletRequest request) {
        AccountSignup accountSignup = requireSignup(request, SignupStatus.PENDING_VERIFICATION);
        Instant now = clock.instant();
        if (!accountSignup.canTryCode(now, authProperties.maxCodeAttempts())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, CODE_EXPIRED_MESSAGE);
        }
        if (!keyedHasher.matches(EMAIL_CODE_PURPOSE, code == null ? "" : code.strip(), accountSignup.getCodeHash())) {
            accountSignup.recordWrongCode();
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, WRONG_CODE_MESSAGE);
        }
        accountSignup.markVerified(now);
        auditService.recordSystemAuditEvent(AuditEventType.SIGNUP_EMAIL_VERIFIED,
                "signup #" + accountSignup.getSignupId());
    }

    @Transactional
    public void resendCode(HttpServletRequest request) {
        AccountSignup accountSignup = requireSignup(request, SignupStatus.PENDING_VERIFICATION);
        Instant now = clock.instant();
        Instant allowedAt = accountSignup.getCodeSentAt() == null ? now
                : accountSignup.getCodeSentAt().plus(authProperties.emailCodeResendCooldown());
        if (now.isBefore(allowedAt)) {
            throw new TooManyRequestsException("Please wait a minute before asking for a new code.",
                    Duration.between(now, allowedAt));
        }
        sendCode(accountSignup, now);
    }

    @Transactional(readOnly = true)
    public SlugAvailabilityResponse slugAvailability(String slug, HttpServletRequest request) {
        requireSignup(request, SignupStatus.VERIFIED);
        String candidate = slug == null ? "" : slug.strip().toLowerCase(Locale.ROOT);
        return companyDetailsRules.slugProblem(candidate)
                .map(problem -> new SlugAvailabilityResponse(candidate, false, problem))
                .orElseGet(() -> companyRepository.existsBySlug(candidate)
                        ? new SlugAvailabilityResponse(candidate, false, SLUG_TAKEN_MESSAGE)
                        : new SlugAvailabilityResponse(candidate, true, null));
    }

    /** Creates the company and its first OWNER; the browser then may only set up the authenticator. */
    @Transactional
    public CompanyResponse createCompany(CompanyDetailsRequest details, HttpServletRequest request) {
        AccountSignup accountSignup = requireSignup(request, SignupStatus.VERIFIED);
        companyDetailsRules.requireValidDetails(details.name(), details.businessType(), details.country(),
                details.timeZone(), details.teamSize());
        String slug = details.slug() == null || details.slug().isBlank()
                ? CompanyDetailsRules.suggestSlug(details.name()) : details.slug().strip().toLowerCase(Locale.ROOT);
        companyDetailsRules.slugProblem(slug).ifPresent(problem -> {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, problem);
        });
        if (companyRepository.existsBySlug(slug)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, SLUG_TAKEN_MESSAGE);
        }
        Company company;
        try {
            company = companyRepository.saveAndFlush(new Company(details.name().strip(), slug, details.businessType(),
                    details.country(), details.timeZone(), details.teamSize()));
        } catch (DataIntegrityViolationException takenMeanwhile) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, SLUG_TAKEN_MESSAGE);
        }
        UserAccount owner = userAccountRepository.save(UserAccount.companyOwner(company.getCompanyId(),
                accountSignup.getName(), accountSignup.getEmail(), accountSignup.getPasswordHash()));
        accountSignup.markCompleted(clock.instant());
        HttpSession session = request.getSession(true);
        session.removeAttribute(UserSessionService.SIGNUP_ID_KEY);
        session.setAttribute(UserSessionService.ENROLMENT_KEY,
                new AuthenticatorEnrolment(company.getCompanyId(), owner.getUserAccountId()));
        companyContext.runAs(company.getCompanyId(), () -> auditService.recordAuditEvent(
                AuditEventType.COMPANY_CREATED, owner.getUserAccountId(), null, slug));
        return new CompanyResponse(company.getCompanyId(), company.getName(), company.getSlug());
    }

    private AccountSignup requireSignup(HttpServletRequest request, SignupStatus requiredStatus) {
        HttpSession session = request.getSession(false);
        Object signupId = session == null ? null : session.getAttribute(UserSessionService.SIGNUP_ID_KEY);
        return (signupId instanceof Long id ? accountSignupRepository.findById(id) : java.util.Optional.<AccountSignup>empty())
                .filter(accountSignup -> accountSignup.getSignupStatus() == requiredStatus)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, NO_SIGNUP_MESSAGE));
    }

    private void sendCode(AccountSignup accountSignup, Instant now) {
        String code = keyedHasher.newNumericCode();
        accountSignup.newCode(keyedHasher.hash(EMAIL_CODE_PURPOSE, code), now,
                now.plus(authProperties.emailCodeTimeToLive()));
        emailSender.send(accountSignup.getEmail(), "Your SecureDev code",
                "Your SecureDev verification code is " + code + "\n\nIt expires in "
                        + authProperties.emailCodeTimeToLive().toMinutes()
                        + " minutes. If you did not sign up, you can ignore this email.\n");
    }

    static String normalizeEmail(String email) {
        String cleanEmail = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        if (cleanEmail.length() > EMAIL_MAX || !EMAIL.matcher(cleanEmail).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid email address");
        }
        return cleanEmail;
    }
}
