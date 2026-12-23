package com.securedev.backend.company;

import java.time.Instant;

public final class CompanySettingsResponses {

    private CompanySettingsResponses() {
    }

    /** @param slug read-only: people type it to sign in */
    public record CompanySettingsResponse(String name, String slug, String businessType, String country, String timeZone,
                                          String teamSize, Instant createdAt) {
    }

    public record UpdateCompanySettingsRequest(String name, String businessType, String country, String timeZone,
                                               String teamSize) {
    }
}
