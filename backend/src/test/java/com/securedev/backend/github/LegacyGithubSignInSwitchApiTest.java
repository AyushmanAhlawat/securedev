package com.securedev.backend.github;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** #9: by default the old GitHub sign-in is gone (404); the GitHub App's install return still works. */
@SpringBootTest
@AutoConfigureMockMvc
class LegacyGithubSignInSwitchApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void offByDefaultTheOldSignInAnswers404() throws Exception {
        mockMvc.perform(get("/api/v1/github/connect")).andExpect(status().isNotFound())
                .andExpect(header().doesNotExist("Location"));
        mockMvc.perform(get("/api/v1/github/callback").param("code", "a-code")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/github/callback").param("installation_id", "42").param("setup_action", "install"))
                .andExpect(status().isFound());
    }
}
