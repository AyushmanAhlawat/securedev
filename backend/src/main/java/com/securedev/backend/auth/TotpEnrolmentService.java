package com.securedev.backend.auth;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.CompanyRepository;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

/**
 * Feature O2: authenticator set-up for a user whose password is checked (new owner, or a sign-in without one yet):
 * enrol (new secret, encrypted at rest, otpauth URI returned once), confirm with one code, ten recovery codes shown
 * once, then the user is signed in.
 */
@Service
public class TotpEnrolmentService {

    static final String ISSUER = "SecureDev";
    static final String RECOVERY_CODE_PURPOSE = "recovery-code";
    static final int RECOVERY_CODE_COUNT = 10;
    static final String NO_ENROLMENT_MESSAGE = "Sign in again to set up your authenticator.";

    private final UserAccountRepository userAccountRepository;
    private final CompanyRepository companyRepository;
    private final RecoveryCodeRepository recoveryCodeRepository;
    private final SecretBox secretBox;
    private final KeyedHasher keyedHasher;
    private final UserSessionService userSessionService;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final Clock clock;

    public TotpEnrolmentService(UserAccountRepository userAccountRepository, CompanyRepository companyRepository,
                                RecoveryCodeRepository recoveryCodeRepository, SecretBox secretBox,
                                KeyedHasher keyedHasher, UserSessionService userSessionService,
                                AuditService auditService, CompanyContext companyContext) {
        this.userAccountRepository = userAccountRepository;
        this.companyRepository = companyRepository;
        this.recoveryCodeRepository = recoveryCodeRepository;
        this.secretBox = secretBox;
        this.keyedHasher = keyedHasher;
        this.userSessionService = userSessionService;
        this.auditService = auditService;
        this.companyContext = companyContext;
        this.clock = Clock.systemUTC();
    }

    /**
     * The key to add to the authenticator app. A pending (not yet confirmed) key is shown again rather than replaced:
     * the page may ask twice (a reload, React StrictMode in development, two tabs) and confirm must check the key the
     * person actually scanned. The row is locked so two simultaneous first calls agree on one key.
     */
    @Transactional
    public String enrol(HttpServletRequest request) {
        AuthenticatorEnrolment enrolment = requireEnrolment(request);
        UserAccount user = userAccountRepository.lockByCompanyIdAndUserAccountId(enrolment.companyId(),
                        enrolment.userAccountId())
                .filter(found -> !found.hasConfirmedTotp())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, NO_ENROLMENT_MESSAGE));
        String slug = companyRepository.findById(enrolment.companyId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, NO_ENROLMENT_MESSAGE))
                .getSlug();
        byte[] secret;
        if (user.getTotpSecretEncrypted() != null) {
            secret = secretBox.decrypt(user.getTotpSecretEncrypted());
        } else {
            secret = Totp.newSecret(keyedHasher.secureRandom());
            user.startTotpEnrolment(secretBox.encrypt(secret));
        }
        return Totp.otpauthUri(ISSUER, slug + ":" + user.getEmail(), secret);
    }

    /** @return the recovery codes (shown once); the user is signed in afterwards */
    @Transactional
    public List<String> confirm(String code, HttpServletRequest request) {
        AuthenticatorEnrolment enrolment = requireEnrolment(request);
        UserAccount user = requireUser(enrolment);
        if (user.getTotpSecretEncrypted() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Start the authenticator set-up first");
        }
        Instant now = clock.instant();
        OptionalLong usedStep = Totp.verify(secretBox.decrypt(user.getTotpSecretEncrypted()),
                code == null ? null : code.strip(), now, null);
        if (usedStep.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, SignupService.WRONG_CODE_MESSAGE);
        }
        user.confirmTotp(now, usedStep.getAsLong());
        List<String> recoveryCodes = replaceRecoveryCodes(user, now);
        user.recordSignIn(now);
        userSessionService.start(user, SignInMethod.PASSWORD, request);
        companyContext.runAs(user.getCompanyId(), () ->
                auditService.recordAuditEvent(AuditEventType.TOTP_ENROLLED, user.getUserAccountId(), null, null));
        return recoveryCodes;
    }

    /**
     * Settings: new recovery codes for a signed-in member, only with a current authenticator code (a used code is
     * refused, as at sign-in). The row is locked so one code cannot be used twice at the same moment.
     *
     * @return the new codes (shown once); the old ones stop working
     */
    @Transactional
    public List<String> regenerateRecoveryCodes(Long companyId, Long userAccountId, String code) {
        UserAccount user = requireCurrentCode(companyId, userAccountId, code);
        List<String> recoveryCodes = replaceRecoveryCodes(user, clock.instant());
        auditService.recordAuditEvent(AuditEventType.RECOVERY_CODES_REGENERATED, userAccountId, null, null);
        return recoveryCodes;
    }

    /**
     * Settings: a sensitive change by a signed-in member needs a current authenticator code; a used code is refused,
     * as at sign-in. The row is locked (join the caller's transaction) so one code cannot be used twice at once.
     *
     * @return the locked account, its code use recorded
     */
    @Transactional
    public UserAccount requireCurrentCode(Long companyId, Long userAccountId, String code) {
        UserAccount user = userAccountRepository.lockByCompanyIdAndUserAccountId(companyId, userAccountId)
                .filter(UserAccount::hasConfirmedTotp)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Set up your authenticator first"));
        OptionalLong usedStep = Totp.verify(secretBox.decrypt(user.getTotpSecretEncrypted()),
                code == null ? null : code.strip(), clock.instant(), user.getTotpLastUsedStep());
        if (usedStep.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, SignupService.WRONG_CODE_MESSAGE);
        }
        user.recordTotpUse(usedStep.getAsLong());
        return user;
    }

    private List<String> replaceRecoveryCodes(UserAccount user, Instant now) {
        recoveryCodeRepository.deleteAllOfUser(user.getCompanyId(), user.getUserAccountId());
        List<String> recoveryCodes = new ArrayList<>();
        for (int index = 0; index < RECOVERY_CODE_COUNT; index++) {
            String recoveryCode = keyedHasher.newRecoveryCode();
            recoveryCodes.add(recoveryCode);
            recoveryCodeRepository.save(new RecoveryCode(user.getCompanyId(), user.getUserAccountId(),
                    keyedHasher.hash(RECOVERY_CODE_PURPOSE, recoveryCode), now));
        }
        return recoveryCodes;
    }

    private static AuthenticatorEnrolment requireEnrolment(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null && session.getAttribute(UserSessionService.ENROLMENT_KEY)
                instanceof AuthenticatorEnrolment enrolment) {
            return enrolment;
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, NO_ENROLMENT_MESSAGE);
    }

    private UserAccount requireUser(AuthenticatorEnrolment enrolment) {
        return userAccountRepository.findByCompanyIdAndUserAccountId(enrolment.companyId(), enrolment.userAccountId())
                .filter(user -> !user.hasConfirmedTotp())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, NO_ENROLMENT_MESSAGE));
    }
}
