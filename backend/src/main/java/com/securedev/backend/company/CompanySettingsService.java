package com.securedev.backend.company;

import com.securedev.backend.company.CompanySettingsResponses.CompanySettingsResponse;
import com.securedev.backend.company.CompanySettingsResponses.UpdateCompanySettingsRequest;

/** Settings → Company (company.settings.manage): name and details; the slug is read-only. */
public interface CompanySettingsService {

    CompanySettingsResponse getCompanySettings();

    CompanySettingsResponse updateCompanySettings(UpdateCompanySettingsRequest request);
}
