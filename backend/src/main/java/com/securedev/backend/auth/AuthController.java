package com.securedev.backend.auth;

import com.securedev.backend.auth.SignupRequests.CodeRequest;
import com.securedev.backend.auth.SignupRequests.RecoveryCodesResponse;
import com.securedev.backend.auth.SignupRequests.SignUpRequest;
import com.securedev.backend.auth.SignupRequests.TotpEnrolmentResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Feature O2: sign-up, authenticator set-up, sign-in, sign-out and password reset (frontend: src/api/auth.ts). */
@RestController
@RequestMapping(AuthController.AUTH_PATH)
public class AuthController {

    public static final String AUTH_PATH = "/api/v1/auth";

    private final SignupService signupService;
    private final TotpEnrolmentService totpEnrolmentService;
    private final SignInService signInService;
    private final PasswordResetService passwordResetService;
    private final UserSessionService userSessionService;

    public AuthController(SignupService signupService, TotpEnrolmentService totpEnrolmentService,
                          SignInService signInService, PasswordResetService passwordResetService,
                          UserSessionService userSessionService) {
        this.signupService = signupService;
        this.totpEnrolmentService = totpEnrolmentService;
        this.signInService = signInService;
        this.passwordResetService = passwordResetService;
        this.userSessionService = userSessionService;
    }

    /** Gives the browser its XSRF-TOKEN cookie (the security config writes it on every response). */
    @GetMapping("/csrf")
    public ResponseEntity<Void> csrf() {
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/signup")
    public ResponseEntity<Void> signUp(@RequestBody SignUpRequest body, HttpServletRequest request) {
        signupService.signUp(body.name(), body.email(), body.password(), request);
        return ResponseEntity.status(201).build();
    }

    @PostMapping("/verify-email")
    public ResponseEntity<Void> verifyEmail(@RequestBody CodeRequest body, HttpServletRequest request) {
        signupService.verifyEmail(body.code(), request);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/verify-email/resend")
    public ResponseEntity<Void> resendEmailCode(HttpServletRequest request) {
        signupService.resendCode(request);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/totp/enrol")
    public TotpEnrolmentResponse enrolTotp(HttpServletRequest request) {
        return new TotpEnrolmentResponse(totpEnrolmentService.enrol(request));
    }

    @PostMapping("/totp/confirm")
    public RecoveryCodesResponse confirmTotp(@RequestBody CodeRequest body, HttpServletRequest request) {
        return new RecoveryCodesResponse(totpEnrolmentService.confirm(body.code(), request));
    }

    @PostMapping("/login")
    public SignInService.SignInStartResponse login(@RequestBody LoginRequest body, HttpServletRequest request) {
        return signInService.start(body.slug(), body.email(), body.password(), request);
    }

    @PostMapping("/login/email-code")
    public ResponseEntity<Void> sendLoginEmailCode(@RequestBody TicketRequest body) {
        signInService.sendEmailCode(body.ticket());
        return ResponseEntity.noContent().build();
    }

    /** O2-G2: the emailed code that allows an account without an authenticator to set one up. */
    @PostMapping("/login/enrolment-code")
    public ResponseEntity<Void> allowAuthenticatorSetup(@RequestBody MfaRequest body, HttpServletRequest request) {
        signInService.allowAuthenticatorSetup(body.ticket(), body.emailCode(), request);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/login/mfa")
    public ResponseEntity<Void> completeLogin(@RequestBody MfaRequest body, HttpServletRequest request) {
        signInService.complete(body.ticket(), body.totp(), body.emailCode(), body.recoveryCode(), request);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        userSessionService.endCurrent(request);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password/forgot")
    public ResponseEntity<Void> forgotPassword(@RequestBody ForgotPasswordRequest body, HttpServletRequest request) {
        passwordResetService.requestReset(body.slug(), body.email(), request);
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/password/reset")
    public ResponseEntity<Void> resetPassword(@RequestBody ResetPasswordRequest body) {
        passwordResetService.resetPassword(body.token(), body.password());
        return ResponseEntity.noContent().build();
    }

    public record LoginRequest(String slug, String email, String password) {
        @Override
        public String toString() {
            return "LoginRequest[hidden]";
        }
    }

    public record TicketRequest(String ticket) {
        @Override
        public String toString() {
            return "TicketRequest[hidden]";
        }
    }

    public record MfaRequest(String ticket, String totp, String emailCode, String recoveryCode) {
        @Override
        public String toString() {
            return "MfaRequest[hidden]";
        }
    }

    public record ForgotPasswordRequest(String slug, String email) {
    }

    public record ResetPasswordRequest(String token, String password) {
        @Override
        public String toString() {
            return "ResetPasswordRequest[hidden]";
        }
    }
}
