package com.securedev.backend.auth;

/** Feature O2 request bodies (the frontend's contract in src/api/auth.ts). Passwords are never logged or echoed. */
public final class SignupRequests {

    private SignupRequests() {
    }

    public record SignUpRequest(String name, String email, String password) {
        @Override
        public String toString() {
            return "SignUpRequest[password hidden]";
        }
    }

    public record CodeRequest(String code) {
        @Override
        public String toString() {
            return "CodeRequest[code hidden]";
        }
    }

    /** slug optional: suggested from the name when blank. */
    public record CompanyDetailsRequest(String name, String slug, String businessType, String country,
                                        String timeZone, String teamSize) {
    }

    public record CompanyResponse(Long companyId, String name, String slug) {
    }

    public record SlugAvailabilityResponse(String slug, boolean available, String reason) {
    }

    public record TotpEnrolmentResponse(String otpauthUri) {
        @Override
        public String toString() {
            return "TotpEnrolmentResponse[hidden]";
        }
    }

    public record RecoveryCodesResponse(java.util.List<String> recoveryCodes) {
        @Override
        public String toString() {
            return "RecoveryCodesResponse[hidden]";
        }
    }
}
