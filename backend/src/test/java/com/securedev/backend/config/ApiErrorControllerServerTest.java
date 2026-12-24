package com.securedev.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A real server (Tomcat's error dispatch, which MockMvc skips) whose Redis is unreachable: a browser that still has an
 * SDSESSION cookie gets the JSON error body with 503 and a clear text, never the Whitelabel HTML page.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "securedev.state.store=redis", "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1",
        "spring.data.redis.timeout=500ms", "securedev.auth.legacy-github-signin=true"})
class ApiErrorControllerServerTest {

    @LocalServerPort
    private int port;

    @Test
    void anUnreachableSessionStoreIsA503JsonErrorNotWhitelabel() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/api/v1/github/connect"))
                .header("Accept", "text/html").header("Cookie", "SDSESSION=00000000-0000-0000-0000-000000000000").build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(503, response.statusCode(), response.body());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
        assertEquals("{\"status\":503,\"error\":\"Service Unavailable\",\"message\":\""
                + ApiErrorController.STORE_UNAVAILABLE_MESSAGE + "\",\"path\":\"/api/v1/github/connect\"}", response.body());
        assertFalse(response.body().contains("Whitelabel") || response.body().contains("127.0.0.1") || response.body().contains("Exception"));
    }

    @Test
    void otherErrorsKeepTheirFixedTexts() {
        assertFalse(ApiErrorController.causedByStore(new IllegalStateException("x")));
        assertTrue(ApiErrorController.causedByStore(new RuntimeException(
                new org.springframework.data.redis.RedisConnectionFailureException("down"))));
    }
}
