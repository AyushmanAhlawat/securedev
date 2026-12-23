package com.securedev.backend.company;

import com.securedev.backend.company.CompanySettingsResponses.CompanySettingsResponse;
import com.securedev.backend.company.CompanySettingsResponses.UpdateCompanySettingsRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Settings → Company. */
@RestController
public class CompanySettingsController {

    private final CompanySettingsService companySettingsService;

    public CompanySettingsController(CompanySettingsService companySettingsService) {
        this.companySettingsService = companySettingsService;
    }

    @GetMapping("/api/v1/company")
    public CompanySettingsResponse getCompanySettings() {
        return companySettingsService.getCompanySettings();
    }

    @PutMapping("/api/v1/company")
    public CompanySettingsResponse updateCompanySettings(@RequestBody UpdateCompanySettingsRequest request) {
        return companySettingsService.updateCompanySettings(request);
    }
}
