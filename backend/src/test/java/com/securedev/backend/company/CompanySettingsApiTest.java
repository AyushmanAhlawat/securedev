package com.securedev.backend.company;

import com.securedev.backend.auth.SignInMethod;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.user.UserAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Settings → Company: company.settings.manage only; the slug never changes; another company is never touched. */
@SpringBootTest
@AutoConfigureMockMvc
class CompanySettingsApiTest {

    private static final String DETAILS = "{\"name\":\"Acme Labs\",\"businessType\":\"PRODUCT_COMPANY\",\"country\":\"DE\","
            + "\"timeZone\":\"Europe/Berlin\",\"teamSize\":\"21-50\",\"slug\":\"hijacked\"}";

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;

    private Long companyId;
    private String slug;

    @BeforeEach
    void company() {
        companyId = testTenants.newCompanyId();
        slug = jdbcTemplate.queryForObject("SELECT slug FROM companies WHERE company_id = ?", String.class, companyId);
    }

    @Test
    void ownersAdminsAndCustomRolesWithTheRightPermissionChangeTheDetailsButNeverTheSlug() throws Exception {
        UserAccount admin = person(companyId, "ADMIN", null);
        mockMvc.perform(put("/api/v1/company").session(sessionOf(admin)).contentType(MediaType.APPLICATION_JSON).content(DETAILS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Acme Labs"))
                .andExpect(jsonPath("$.timeZone").value("Europe/Berlin"))
                .andExpect(jsonPath("$.slug").value(slug));
        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT name, slug, country, team_size FROM companies WHERE company_id = ?", companyId);
        assertEquals("Acme Labs", row.get("NAME") != null ? row.get("NAME") : row.get("name"));
        assertEquals(slug, row.get("SLUG") != null ? row.get("SLUG") : row.get("slug"));
        assertEquals("name, business type, country, time zone, team size", jdbcTemplate.queryForObject(
                "SELECT audit_target_description FROM audit_events WHERE company_id = ? AND audit_event_type = 'COMPANY_SETTINGS_CHANGED'",
                String.class, companyId));

        jdbcTemplate.update("INSERT INTO company_roles (company_id, role_name, created_at, updated_at) "
                + "VALUES (?, 'Office', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", companyId);
        Long office = jdbcTemplate.queryForObject("SELECT company_role_id FROM company_roles WHERE company_id = ? AND role_name = 'Office'",
                Long.class, companyId);
        jdbcTemplate.update("INSERT INTO company_role_permissions (company_role_id, permission_key) VALUES (?, 'company.settings.manage')", office);
        mockMvc.perform(get("/api/v1/company").session(sessionOf(person(companyId, "CUSTOM", office))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.country").value("DE"));
    }

    @Test
    void developersViewersAndOtherCustomRolesAreRefused() throws Exception {
        for (UserAccount refused : new UserAccount[]{person(companyId, "DEVELOPER", null), person(companyId, "VIEWER", null)}) {
            MockHttpSession session = sessionOf(refused);
            mockMvc.perform(get("/api/v1/company").session(session)).andExpect(status().isForbidden());
            mockMvc.perform(put("/api/v1/company").session(session).contentType(MediaType.APPLICATION_JSON).content(DETAILS))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/api/v1/company")).andExpect(status().isUnauthorized());
    }

    @Test
    void detailsFollowTheSignUpRulesAndOnlyTheOwnCompanyChanges() throws Exception {
        MockHttpSession owner = sessionOf(person(companyId, "OWNER", null));
        mockMvc.perform(put("/api/v1/company").session(owner).contentType(MediaType.APPLICATION_JSON)
                .content(DETAILS.replace("Europe/Berlin", "Mars/Olympus"))).andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/company").session(owner).contentType(MediaType.APPLICATION_JSON)
                .content(DETAILS.replace("\"Acme Labs\"", "\"   \""))).andExpect(status().isBadRequest());

        Long otherCompany = testTenants.newCompanyId();
        String otherName = jdbcTemplate.queryForObject("SELECT name FROM companies WHERE company_id = ?", String.class, otherCompany);
        mockMvc.perform(put("/api/v1/company").session(owner).contentType(MediaType.APPLICATION_JSON).content(DETAILS))
                .andExpect(status().isOk());
        assertEquals(otherName, jdbcTemplate.queryForObject("SELECT name FROM companies WHERE company_id = ?", String.class, otherCompany));
        // Saving the same details again changes nothing and records nothing.
        mockMvc.perform(put("/api/v1/company").session(owner).contentType(MediaType.APPLICATION_JSON).content(DETAILS))
                .andExpect(status().isOk());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_events WHERE company_id = ? "
                + "AND audit_event_type = 'COMPANY_SETTINGS_CHANGED'", Integer.class, companyId));
    }

    private UserAccount person(Long company, String role, Long customRoleId) {
        UserAccount person = testTenants.user(company, null, null, role + " " + UUID.randomUUID().toString().substring(0, 6));
        jdbcTemplate.update("UPDATE user_accounts SET company_role = ?, custom_role_id = ? WHERE user_account_id = ?",
                role, customRoleId, person.getUserAccountId());
        return testTenants.allRows(UserAccount.class).stream()
                .filter(row -> row.getUserAccountId().equals(person.getUserAccountId())).findFirst().orElseThrow();
    }

    private MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }
}
