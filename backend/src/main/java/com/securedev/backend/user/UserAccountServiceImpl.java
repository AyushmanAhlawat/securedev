package com.securedev.backend.user;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

@Service
public class UserAccountServiceImpl implements UserAccountService {

    private final UserAccountRepository userAccountRepository;

    public UserAccountServiceImpl(UserAccountRepository userAccountRepository) {
        this.userAccountRepository = userAccountRepository;
    }

    static final String NO_LINKED_ACCOUNT_MESSAGE =
            "No SecureDev account is linked to this GitHub account. Ask your company to invite you.";
    /** O3-B2: a linked GitHub identity never replaces password + authenticator. */
    static final String PASSWORD_ACCOUNT_MESSAGE =
            "This account signs in with its email, password and authenticator, not with GitHub.";
    static final String SEVERAL_LINKED_ACCOUNTS_MESSAGE =
            "This GitHub account is linked to several companies; sign in with your company account";

    @Override
    @Transactional
    public UserAccount signInGithubUser(Long githubUserId, String githubLogin, String displayName) {
        if (githubUserId == null || githubLogin == null || githubLogin.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "GitHub identity is incomplete");
        }
        List<UserAccount> linkedUserAccounts = userAccountRepository.findAllByGithubUserId(githubUserId);
        if (linkedUserAccounts.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, NO_LINKED_ACCOUNT_MESSAGE);
        }
        if (linkedUserAccounts.size() > 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, SEVERAL_LINKED_ACCOUNTS_MESSAGE);
        }
        // Returning user: keep the profile in sync (username can change on GitHub); saved at the end of the transaction.
        UserAccount userAccount = linkedUserAccounts.getFirst();
        if (userAccount.getUserStatus() == UserAccountStatus.REMOVED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, NO_LINKED_ACCOUNT_MESSAGE); // Feature O3
        }
        // O3-B2: the legacy GitHub sign-in is only for accounts made before passwords; once an account has a password
        // (signed up, accepted an invite) its GitHub identity is only an identity, never a way in.
        if (userAccount.getPasswordHash() != null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, PASSWORD_ACCOUNT_MESSAGE);
        }
        userAccount.updateGithubProfile(githubLogin, displayName);
        return userAccount;
    }

    @Override
    @Transactional(readOnly = true)
    public UserAccount getUserAccountById(Long companyId, Long userAccountId) {
        return userAccountRepository.findByCompanyIdAndUserAccountId(companyId, userAccountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserAccount> findUserAccountByGithubLogin(Long companyId, String githubLogin) {
        if (githubLogin == null || githubLogin.isBlank()) {
            return Optional.empty();
        }
        return userAccountRepository.findByCompanyIdAndGithubLoginIgnoreCase(companyId, githubLogin.trim());
    }
}
