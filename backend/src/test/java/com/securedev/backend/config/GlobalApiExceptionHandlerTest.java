package com.securedev.backend.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(GlobalApiExceptionHandlerTest.ErrorThrowingTestControllerConfiguration.class)
class GlobalApiExceptionHandlerTest {

    /** Under /api/v1/workspaces/** so security lets the anonymous test request reach the controller. */
    private static final String TEST_PATH = "/api/v1/workspaces/ws-error-test/error-handler-test";
    private static final String SECRET_LOOKING_TEXT = "ghs_notARealTokenForErrorTest at /Users/someone/secret/path";

    /** Imported only by this test; the nested controller is registered as its member class. */
    @TestConfiguration
    static class ErrorThrowingTestControllerConfiguration {
        @RestController
        @RequestMapping(TEST_PATH)
        static class ErrorThrowingTestController {

            record NamedRequest(@Size(max = 5) String name) {
            }

            @GetMapping("/conflict")
            String conflict() {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A branch with this name already exists");
            }

            @GetMapping("/crash")
            String crash() {
                throw new IllegalStateException(SECRET_LOOKING_TEXT);
            }

            @GetMapping("/needs-param")
            String needsParam(@RequestParam("path") String path) {
                return path;
            }

            @PostMapping("/validated")
            String validated(@Valid @RequestBody NamedRequest namedRequest) {
                return namedRequest.name();
            }
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void responseStatusExceptionShowsItsSafeReason() throws Exception {
        mockMvc.perform(get(TEST_PATH + "/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").value("A branch with this name already exists"))
                .andExpect(jsonPath("$.path").value(TEST_PATH + "/conflict"));
    }

    @Test
    void realRouteWithoutSessionShowsTheSignInMessage() throws Exception {
        mockMvc.perform(get("/api/v1/workspaces/ws-00000000"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Please sign in with GitHub"));
    }

    @Test
    void unexpectedExceptionNeverShowsItsTextPathOrStackTrace() throws Exception {
        String responseBody = mockMvc.perform(get(TEST_PATH + "/crash"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.message").value(GlobalApiExceptionHandler.UNEXPECTED_ERROR_MESSAGE))
                .andReturn().getResponse().getContentAsString();
        for (String forbiddenText : new String[]{"ghs_", "/Users/", "IllegalStateException", "at com.", "trace"}) {
            assertFalse(responseBody.contains(forbiddenText), "500 body must not contain " + forbiddenText);
        }
    }

    @Test
    void validationErrorsNameTheFieldButNeverEchoTheValue() throws Exception {
        String responseBody = mockMvc.perform(post(TEST_PATH + "/validated")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"tooLongSecretValue\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for field(s): name"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(responseBody.contains("tooLongSecretValue"));

        String badJsonBody = mockMvc.perform(post(TEST_PATH + "/validated")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": secretUnquoted"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed or unreadable request body"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(badJsonBody.contains("secretUnquoted"));

        mockMvc.perform(get(TEST_PATH + "/needs-param"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Missing request parameter: path"));
    }

    @Test
    void frameworkErrorsKeepTheirStatus() throws Exception {
        mockMvc.perform(post(TEST_PATH + "/conflict"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.message").value("Method Not Allowed"));
    }
}
