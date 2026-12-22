package com.securedev.backend.user;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

@Component
public class SessionCurrentUserProvider implements CurrentUserProvider {

    /** Session key; prefixed so it never clashes with other attributes. */
    private static final String SESSION_USER_ACCOUNT_ID_KEY = "securedev.userAccountId";
    /** Feature O1: the company chosen at sign-in; a session without it is not signed in. */
    private static final String SESSION_COMPANY_ID_KEY = "securedev.companyId";

    private final UserAccountService userAccountService;

    public SessionCurrentUserProvider(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    @Override
    public Long getCurrentUserAccountId() {
        HttpSession httpSession = currentHttpRequest().getSession(false); // don't create one
        Object storedUserAccountId =
                (httpSession == null) ? null : httpSession.getAttribute(SESSION_USER_ACCOUNT_ID_KEY);
        Object storedCompanyId = (httpSession == null) ? null : httpSession.getAttribute(SESSION_COMPANY_ID_KEY);

        if (!(storedUserAccountId instanceof Long userAccountId) || !(storedCompanyId instanceof Long)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in with GitHub");
        }
        return userAccountId;
    }

    @Override
    public Long getCurrentCompanyId() {
        getCurrentUserAccountId(); // 401 unless the session holds both
        return (Long) currentHttpRequest().getSession(false).getAttribute(SESSION_COMPANY_ID_KEY);
    }

    @Override
    public Optional<Long> findCurrentCompanyId() {
        HttpSession httpSession = currentHttpRequest().getSession(false);
        return httpSession != null && httpSession.getAttribute(SESSION_USER_ACCOUNT_ID_KEY) instanceof Long
                && httpSession.getAttribute(SESSION_COMPANY_ID_KEY) instanceof Long companyId
                ? Optional.of(companyId) : Optional.empty();
    }

    @Override
    public UserAccount getCurrentUserAccount() {
        return userAccountService.getUserAccountById(getCurrentCompanyId(), getCurrentUserAccountId());
    }

    @Override
    public void signInCurrentUser(Long userAccountId, Long companyId) {
        HttpServletRequest httpRequest = currentHttpRequest();
        httpRequest.getSession(true);       // make sure a session exists
        httpRequest.changeSessionId();      // new id after login: blocks session-fixation attacks
        httpRequest.getSession().setAttribute(SESSION_USER_ACCOUNT_ID_KEY, userAccountId);
        httpRequest.getSession().setAttribute(SESSION_COMPANY_ID_KEY, companyId);
    }

    /** The HTTP request being handled right now (works in any Spring bean). */
    private HttpServletRequest currentHttpRequest() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            throw new IllegalStateException("No HTTP request in progress");
        }
        return attributes.getRequest();
    }
}