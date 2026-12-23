package com.securedev.backend.profile;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.AuthRateLimiter;
import com.securedev.backend.auth.PasswordPolicy;
import com.securedev.backend.auth.RecoveryCodeRepository;
import com.securedev.backend.auth.TotpEnrolmentService;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.profile.ProfileResponses.PasswordChangedResponse;
import com.securedev.backend.profile.ProfileResponses.ProfileResponse;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class ProfileServiceImpl implements ProfileService {

    static final int NAME_MAX = 100;
    /** Wrong current passwords and wrong authenticator codes, per member per minute. */
    static final int CHECKS_PER_MINUTE = 5;
    static final String WRONG_PASSWORD_MESSAGE = "Your current password is not correct";

    private final CurrentUserProvider currentUserProvider;
    private final UserAccountRepository userAccountRepository;
    private final RecoveryCodeRepository recoveryCodeRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final UserSessionService userSessionService;
    private final TotpEnrolmentService totpEnrolmentService;
    private final AuthRateLimiter authRateLimiter;
    private final AuditService auditService;

    public ProfileServiceImpl(CurrentUserProvider currentUserProvider, UserAccountRepository userAccountRepository,
                              RecoveryCodeRepository recoveryCodeRepository, PasswordEncoder passwordEncoder,
                              PasswordPolicy passwordPolicy, UserSessionService userSessionService,
                              TotpEnrolmentService totpEnrolmentService, AuthRateLimiter authRateLimiter,
                              AuditService auditService) {
        this.currentUserProvider = currentUserProvider;
        this.userAccountRepository = userAccountRepository;
        this.recoveryCodeRepository = recoveryCodeRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.userSessionService = userSessionService;
        this.totpEnrolmentService = totpEnrolmentService;
        this.authRateLimiter = authRateLimiter;
        this.auditService = auditService;
    }

    @Override
    @Transactional(readOnly = true)
    public ProfileResponse getMyProfile() {
        return toResponse(currentUserProvider.getCurrentUserAccount());
    }

    @Override
    @Transactional
    public ProfileResponse rename(String displayName) {
        String name = displayName == null ? "" : displayName.strip();
        if (name.isEmpty() || name.length() > NAME_MAX
                || name.codePoints().anyMatch(codePoint -> Character.isISOControl(codePoint)
                || Character.getType(codePoint) == Character.FORMAT)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Your name must be 1 to 100 characters of plain text");
        }
        UserAccount me = currentUser();
        me.rename(name);
        auditService.recordAuditEvent(AuditEventType.PROFILE_UPDATED, me.getUserAccountId(), null, null);
        return toResponse(me);
    }

    @Override
    @Transactional
    public PasswordChangedResponse changePassword(String currentPassword, String newPassword, HttpServletRequest request) {
        UserAccount me = currentUser();
        authRateLimiter.acquire("password-change:" + me.getUserAccountId(), CHECKS_PER_MINUTE);
        if (me.getPasswordHash() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This account has no password yet");
        }
        if (!passwordEncoder.matches(currentPassword == null ? "" : currentPassword, me.getPasswordHash())) {
            auditService.recordAuditEvent(AuditEventType.PASSWORD_CHANGE_REFUSED, me.getUserAccountId(), null, null);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, WRONG_PASSWORD_MESSAGE);
        }
        passwordPolicy.requireAcceptable(newPassword);
        me.changePassword(passwordEncoder.encode(newPassword));
        int endedSessions = userSessionService.revokeOtherSessions(me.getCompanyId(), me.getUserAccountId(), request);
        auditService.recordAuditEvent(AuditEventType.PASSWORD_CHANGED, me.getUserAccountId(), null,
                endedSessions + " other session(s) ended");
        return new PasswordChangedResponse(endedSessions);
    }

    @Override
    public List<String> regenerateRecoveryCodes(String code) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        authRateLimiter.acquire("recovery-codes:" + me.getUserAccountId(), CHECKS_PER_MINUTE);
        return totpEnrolmentService.regenerateRecoveryCodes(me.getCompanyId(), me.getUserAccountId(), code);
    }

    private UserAccount currentUser() {
        UserAccount signedIn = currentUserProvider.getCurrentUserAccount();
        return userAccountRepository.findByCompanyIdAndUserAccountId(signedIn.getCompanyId(), signedIn.getUserAccountId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in"));
    }

    private ProfileResponse toResponse(UserAccount user) {
        return new ProfileResponse(user.getDisplayName(), user.getEmail(), user.getGithubLogin(), user.hasConfirmedTotp(),
                recoveryCodeRepository.findAllByCompanyIdAndUserAccountIdAndUsedAtIsNull(user.getCompanyId(),
                        user.getUserAccountId()).size());
    }
}
