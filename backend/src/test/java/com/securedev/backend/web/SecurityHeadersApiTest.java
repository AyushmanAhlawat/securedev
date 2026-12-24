package com.securedev.backend.web;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * J2.2/J2.7 with the production cookie and proxy settings: API answers carry the security headers, the CSRF cookie
 * is Secure, and HSTS is sent once the proxy says the browser used https.
 */
@SpringBootTest(properties = {"securedev.web.secure-cookies=true", "securedev.web.trusted-proxies=127.0.0.1"})
class SecurityHeadersApiTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private FilterRegistrationBean<ClientAddressFilter> clientAddressFilter;

    private MockMvc mockMvc;

    @BeforeEach
    void mockMvcWithTheProxyFilter() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(clientAddressFilter.getFilter()).apply(springSecurity()).build();
    }

    @Test
    void apiAnswersCarryTheSecurityHeadersAndASecureCsrfCookie() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf").with(request -> {
                    request.setRemoteAddr("127.0.0.1");
                    request.addHeader("X-Forwarded-For", "203.0.113.7");
                    request.addHeader("X-Forwarded-Proto", "https");
                    return request;
                }))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Content-Security-Policy",
                        "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Strict-Transport-Security", "max-age=31536000 ; includeSubDomains"))
                .andReturn();
        assertTrue(result.getResponse().getHeader("Permissions-Policy").contains("camera=()"));
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf);
        assertTrue(xsrf.getSecure(), "Secure");
        assertEquals("Lax", xsrf.getAttribute("SameSite"));
    }

    @Test
    void plainHttpFromAnUntrustedPeerGetsNoHsts() throws Exception {
        mockMvc.perform(get("/api/v1/auth/csrf").with(request -> {
                    request.setRemoteAddr("203.0.113.7");
                    request.addHeader("X-Forwarded-Proto", "https");
                    return request;
                }))
                .andExpect(status().isNoContent())
                .andExpect(header().doesNotExist("Strict-Transport-Security"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }
}
