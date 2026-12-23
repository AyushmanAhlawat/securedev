package com.securedev.backend.auth;

import com.securedev.backend.auth.SignupRequests.CompanyDetailsRequest;
import com.securedev.backend.auth.SignupRequests.CompanyResponse;
import com.securedev.backend.auth.SignupRequests.SlugAvailabilityResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Feature O2: the company step of a sign-up (only for a sign-up whose email is verified, in its own session). */
@RestController
@RequestMapping("/api/v1/companies")
public class CompanySignupController {

    private final SignupService signupService;
    private final AuthRateLimiter authRateLimiter;

    public CompanySignupController(SignupService signupService, AuthRateLimiter authRateLimiter) {
        this.signupService = signupService;
        this.authRateLimiter = authRateLimiter;
    }

    @PostMapping
    public ResponseEntity<CompanyResponse> createCompany(@RequestBody CompanyDetailsRequest body,
                                                         HttpServletRequest request) {
        return ResponseEntity.status(201).body(signupService.createCompany(body, request));
    }

    /** Only after a verified sign-up, rate limited: not a way to list companies. */
    @GetMapping("/slug-availability")
    public SlugAvailabilityResponse slugAvailability(@RequestParam("slug") String slug, HttpServletRequest request) {
        authRateLimiter.acquire("slug-ip:" + request.getRemoteAddr(), 30);
        return signupService.slugAvailability(slug, request);
    }
}
