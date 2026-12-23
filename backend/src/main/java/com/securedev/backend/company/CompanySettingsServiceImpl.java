package com.securedev.backend.company;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.CompanyDetailsRules;
import com.securedev.backend.company.CompanySettingsResponses.CompanySettingsResponse;
import com.securedev.backend.company.CompanySettingsResponses.UpdateCompanySettingsRequest;
import com.securedev.backend.user.UserAccount;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Service
public class CompanySettingsServiceImpl implements CompanySettingsService {

    private final PermissionService permissionService;
    private final CompanyRepository companyRepository;
    private final CompanyDetailsRules companyDetailsRules;
    private final AuditService auditService;

    public CompanySettingsServiceImpl(PermissionService permissionService, CompanyRepository companyRepository,
                                      CompanyDetailsRules companyDetailsRules, AuditService auditService) {
        this.permissionService = permissionService;
        this.companyRepository = companyRepository;
        this.companyDetailsRules = companyDetailsRules;
        this.auditService = auditService;
    }

    @Override
    @Transactional(readOnly = true)
    public CompanySettingsResponse getCompanySettings() {
        return toResponse(requireCompany(permissionService.requirePermission(Permission.COMPANY_SETTINGS_MANAGE)));
    }

    @Override
    @Transactional
    public CompanySettingsResponse updateCompanySettings(UpdateCompanySettingsRequest request) {
        UserAccount editor = permissionService.requirePermission(Permission.COMPANY_SETTINGS_MANAGE);
        Company company = requireCompany(editor);
        String name = request.name() == null ? null : request.name().strip();
        companyDetailsRules.requireValidDetails(name, request.businessType(), request.country(), request.timeZone(),
                request.teamSize());
        List<String> changed = new ArrayList<>();
        addIfChanged(changed, "name", company.getName(), name);
        addIfChanged(changed, "business type", company.getBusinessType(), request.businessType());
        addIfChanged(changed, "country", company.getCountry(), request.country());
        addIfChanged(changed, "time zone", company.getTimeZone(), request.timeZone());
        addIfChanged(changed, "team size", company.getTeamSize(), request.teamSize());
        if (!changed.isEmpty()) {
            company.updateDetails(name, request.businessType(), request.country(), request.timeZone(), request.teamSize());
            auditService.recordAuditEvent(AuditEventType.COMPANY_SETTINGS_CHANGED, editor.getUserAccountId(), null,
                    String.join(", ", changed));
        }
        return toResponse(company);
    }

    private static void addIfChanged(List<String> changed, String field, String before, String after) {
        if (!Objects.equals(before, after)) {
            changed.add(field);
        }
    }

    private Company requireCompany(UserAccount user) {
        return companyRepository.findById(user.getCompanyId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Company not found"));
    }

    private static CompanySettingsResponse toResponse(Company company) {
        return new CompanySettingsResponse(company.getName(), company.getSlug(), company.getBusinessType(),
                company.getCountry(), company.getTimeZone(), company.getTeamSize(), company.getCreatedAt());
    }
}
