package com.securedev.backend.auth;

import com.securedev.backend.user.CurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Feature O2: my signed-in browsers; end one, or all the others. */
@RestController
@RequestMapping("/api/v1/me/sessions")
public class MySessionsController {

    private final UserSessionService userSessionService;
    private final CurrentUserProvider currentUserProvider;

    public MySessionsController(UserSessionService userSessionService, CurrentUserProvider currentUserProvider) {
        this.userSessionService = userSessionService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public List<UserSessionResponse> listMySessions(HttpServletRequest request) {
        return userSessionService.listOwnSessions(currentUserProvider.getCurrentCompanyId(),
                currentUserProvider.getCurrentUserAccountId(), request);
    }

    @DeleteMapping("/{sessionId}")
    public ResponseEntity<Void> endSession(@PathVariable String sessionId) {
        userSessionService.revokeOwnSession(currentUserProvider.getCurrentCompanyId(),
                currentUserProvider.getCurrentUserAccountId(), sessionId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/end-others")
    public Map<String, Integer> endOtherSessions(HttpServletRequest request) {
        return Map.of("endedSessions", userSessionService.revokeOtherSessions(currentUserProvider.getCurrentCompanyId(),
                currentUserProvider.getCurrentUserAccountId(), request));
    }
}
