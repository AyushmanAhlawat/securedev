package com.securedev.backend.config;

import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.stereotype.Component;
import org.springframework.test.web.servlet.setup.ConfigurableMockMvcBuilder;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Feature O2 tests: since CSRF is on for every write, MockMvc requests carry a valid token by default (like the
 * frontend's X-XSRF-TOKEN). CsrfProtectionApiTest builds its own MockMvc without this to prove refusals.
 */
@Component
public class CsrfTokenByDefaultMockMvc implements MockMvcBuilderCustomizer {

    @Override
    public void customize(ConfigurableMockMvcBuilder<?> builder) {
        builder.defaultRequest(get("/").with(csrf()));
    }
}
