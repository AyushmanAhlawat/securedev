package com.securedev.backend.user;

import com.securedev.backend.user.dto.UserAccountResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
public class UserAccountController {

    private final CurrentUserProvider currentUserProvider;

    public UserAccountController(CurrentUserProvider currentUserProvider) {
        this.currentUserProvider = currentUserProvider;
    }

    /** GET /api/v1/users/me → signed-in user, or 401 if not signed in. */
    @GetMapping("/me")
    public ResponseEntity<UserAccountResponse> getSignedInUserAccount() {
        return ResponseEntity.ok(
                UserAccountResponse.from(currentUserProvider.getCurrentUserAccount())
        );
    }
}