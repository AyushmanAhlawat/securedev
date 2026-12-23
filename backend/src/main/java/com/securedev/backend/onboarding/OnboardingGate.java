package com.securedev.backend.onboarding;

import com.securedev.backend.user.SessionCurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

/**
 * Feature O4: the server side of the onboarding gate. While the signed-in company has not connected GitHub or chosen
 * a repository, project, workspace, notification and activity routes answer 403 ONBOARDING_INCOMPLETE (/me, sign-in,
 * onboarding and the GitHub connect routes keep working). Not signed in: the route itself answers 401.
 * Exception: POST /api/v1/projects (connecting a repository) is itself a way to finish "choose repositories".
 */
@Component
public class OnboardingGate implements HandlerInterceptor {

    static final String ERROR_CODE = "ONBOARDING_INCOMPLETE";
    static final String MESSAGE = "Finish setting up your company first: connect GitHub and choose a repository.";

    private final OnboardingService onboardingService;

    public OnboardingGate(OnboardingService onboardingService) {
        this.onboardingService = onboardingService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(SessionCurrentUserProvider.SESSION_COMPANY_ID_KEY)
                instanceof Long companyId)) {
            return true;
        }
        if (!onboardingService.blocksProjectData(companyId) || isConnectingARepository(request, companyId)) {
            return true;
        }
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"status\":403,\"error\":\"" + ERROR_CODE + "\",\"message\":\"" + MESSAGE
                + "\",\"path\":\"" + request.getRequestURI().replace("\\", "").replace("\"", "") + "\"}");
        return false;
    }

    /** Connecting a repository (legacy route) needs GitHub connected; it then completes the last blocking step. */
    private boolean isConnectingARepository(HttpServletRequest request, Long companyId) {
        return "POST".equals(request.getMethod()) && "/api/v1/projects".equals(request.getRequestURI())
                && onboardingService.isGithubConnectedFor(companyId);
    }
}
