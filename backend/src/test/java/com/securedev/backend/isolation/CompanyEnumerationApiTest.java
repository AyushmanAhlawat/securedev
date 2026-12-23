package com.securedev.backend.isolation;

import com.securedev.backend.email.TestEmailSender;
import com.securedev.backend.isolation.RealSignIn.Account;
import com.securedev.backend.isolation.RealSignIn.Browser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Feature O5: one company's slug and people's emails give no hints to anyone outside it — sign-in, password reset
 * and sign-up answer the same whether the slug, the email or the pair exists; slug checks need a verified sign-up.
 */
@SpringBootTest(properties = {
        "securedev.auth.login-attempts-per-minute-per-ip=1000",
        "securedev.auth.login-attempts-per-minute-per-company=1000"})
@AutoConfigureMockMvc
class CompanyEnumerationApiTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TestEmailSender testEmailSender;

    private Account companyA;
    private Account companyB;

    @BeforeEach
    void twoCompanies() throws Exception {
        RealSignIn realSignIn = new RealSignIn(mockMvc, testEmailSender);
        companyA = realSignIn.signUpCompany("Alpha " + UUID.randomUUID().toString().substring(0, 6));
        companyB = realSignIn.signUpCompany("Bravo " + UUID.randomUUID().toString().substring(0, 6));
    }

    @Test
    void signInAnswersTheSameForAnotherCompanysEmailAnUnknownSlugOrAWrongPassword() throws Exception {
        String unknownEmail = "nobody-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
        List<String> bodies = List.of(
                RealSignIn.loginBody(companyB.slug(), companyA.email(), RealSignIn.PASSWORD),   // A's person, B's slug
                RealSignIn.loginBody(companyB.slug(), unknownEmail, RealSignIn.PASSWORD),
                RealSignIn.loginBody("no-such-" + UUID.randomUUID().toString().substring(0, 6), companyA.email(), RealSignIn.PASSWORD),
                RealSignIn.loginBody(companyA.slug(), companyA.email(), "a wrong but long passphrase"));
        MockHttpServletResponse first = postAnonymously("/api/v1/auth/login", bodies.getFirst());
        for (String body : bodies) {
            MockHttpServletResponse response = postAnonymously("/api/v1/auth/login", body);
            assertEquals(first.getStatus(), response.getStatus(), body);
            assertEquals(first.getContentAsString(), response.getContentAsString(), body);
        }
        assertEquals(401, first.getStatus());
    }

    @Test
    void passwordResetAnswersTheSameAndMailsOnlyTheRightCompanysPerson() throws Exception {
        int mailsToA = testEmailSender.sentTo(companyA.email()).size();
        for (String body : List.of(
                "{\"slug\":\"" + companyB.slug() + "\",\"email\":\"" + companyA.email() + "\"}",
                "{\"slug\":\"no-such-slug-o5\",\"email\":\"" + companyA.email() + "\"}",
                "{\"slug\":\"" + companyB.slug() + "\",\"email\":\"nobody@example.com\"}")) {
            MockHttpServletResponse response = postAnonymously("/api/v1/auth/password/forgot", body);
            assertEquals(202, response.getStatus(), body);
            assertEquals("", response.getContentAsString(), body);
        }
        assertEquals(mailsToA, testEmailSender.sentTo(companyA.email()).size(), "B's slug never mails A's person");
        assertEquals(202, postAnonymously("/api/v1/auth/password/forgot",
                "{\"slug\":\"" + companyA.slug() + "\",\"email\":\"" + companyA.email() + "\"}").getStatus());
        assertEquals(mailsToA + 1, testEmailSender.sentTo(companyA.email()).size());
    }

    @Test
    void signUpWithAnEmailInUseElsewhereLooksLikeAnyOtherSignUp() throws Exception {
        MockHttpServletResponse inUse = postAnonymously("/api/v1/auth/signup",
                "{\"name\":\"X\",\"email\":\"" + companyA.email() + "\",\"password\":\"" + RealSignIn.PASSWORD + "\"}");
        MockHttpServletResponse fresh = postAnonymously("/api/v1/auth/signup", "{\"name\":\"X\",\"email\":\"fresh-"
                + UUID.randomUUID().toString().substring(0, 6) + "@example.com\",\"password\":\"" + RealSignIn.PASSWORD + "\"}");
        assertEquals(fresh.getStatus(), inUse.getStatus());
        assertEquals(fresh.getContentAsString(), inUse.getContentAsString());
    }

    @Test
    void slugChecksNeedAVerifiedSignUpAndAnswerTheSameBeforeIt() throws Exception {
        Browser anonymous = new Browser(mockMvc);
        MockHttpServletResponse taken = anonymous.send(get("/api/v1/companies/slug-availability")
                .param("slug", companyA.slug()), 401).getResponse();
        MockHttpServletResponse free = anonymous.send(get("/api/v1/companies/slug-availability")
                .param("slug", "free-" + UUID.randomUUID().toString().substring(0, 6)), 401).getResponse();
        assertEquals(free.getContentAsString(), taken.getContentAsString());
    }

    private MockHttpServletResponse postAnonymously(String path, String json) throws Exception {
        return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse();
    }
}
