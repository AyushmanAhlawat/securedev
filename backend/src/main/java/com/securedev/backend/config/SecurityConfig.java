package com.securedev.backend.config;

import com.securedev.backend.auth.SessionValidationFilter;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.githubwebhook.GithubWebhookController;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import com.securedev.backend.web.WebProperties;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Feature O2: who may call what. Sign-in state lives in the server-side session (cookie SDSESSION) and is checked in
 * code (401 from CurrentUserProvider); this chain adds CSRF for every state-changing call (XSRF-TOKEN cookie →
 * X-XSRF-TOKEN header; only the HMAC-signed GitHub webhook is exempt; the preview listener never reaches this
 * chain), CORS for the configured frontend origin only, the session check on every request, and the same JSON error
 * body as the controllers for anything this chain refuses.
 */
@Configuration
public class SecurityConfig {

    static final String API_CONTENT_SECURITY_POLICY = "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
    /** The same list the proxy sends with the SPA (deploy/caddy/Caddyfile). */
    public static final String PERMISSIONS_POLICY = "camera=(), microphone=(), geolocation=(), payment=(), usb=(), "
            + "serial=(), bluetooth=(), hid=(), display-capture=(), interest-cohort=()";
    static final String CSRF_REFUSED_MESSAGE = "This request is missing a valid CSRF token. Reload the page and try again.";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, UserSessionService userSessionService,
                                                   WebProperties webProperties) throws Exception {
        // J2.2: the SPA reads XSRF-TOKEN (not HttpOnly); Secure behind TLS.
        CookieCsrfTokenRepository csrfTokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfTokenRepository.setCookieCustomizer(cookie -> cookie.secure(webProperties.secureCookies()).sameSite("Lax"));

        http
                .csrf(csrf -> csrf
                        .spa()
                        .csrfTokenRepository(csrfTokenRepository)
                        // Exactly this path: GitHub has no session/CSRF token; the HMAC signature protects it.
                        .ignoringRequestMatchers(GithubWebhookController.GITHUB_WEBHOOK_PATH))
                .cors(cors -> { })
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .addFilterAfter(new SessionValidationFilter(userSessionService), CsrfFilter.class)
                .exceptionHandling(exceptions -> exceptions
                        .accessDeniedHandler((request, response, denied) ->
                                writeError(request, response, HttpStatus.FORBIDDEN, CSRF_REFUSED_MESSAGE))
                        .authenticationEntryPoint((request, response, unauthenticated) ->
                                writeError(request, response, HttpStatus.UNAUTHORIZED, "Please sign in")))
                // J2.7: API answers are JSON only: nothing may load, run or frame them. HSTS only on https requests.
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(API_CONTENT_SECURITY_POLICY))
                        .frameOptions(frame -> frame.deny())
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31_536_000))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", PERMISSIONS_POLICY)))
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .authorizeHttpRequests(auth -> auth
                        // Open routes; each checks the signed-in session (or sign-up / enrolment state) itself.
                        // Anything not listed is refused (401), even under /api/v1.
                        .requestMatchers(
                                GithubWebhookController.GITHUB_WEBHOOK_PATH,
                                // Exactly this path: the one-time ticket is the authentication (checked at handshake).
                                TerminalWebSocketConfig.TERMINAL_WEBSOCKET_PATH,
                                "/api/v1/github/connect",
                                "/api/v1/github/callback",
                                "/api/v1/auth/**",
                                "/api/v1/companies",
                                "/api/v1/companies/**",
                                "/api/v1/workspaces",
                                "/api/v1/workspaces/**",
                                "/api/v1/users/me",
                                "/api/v1/projects",
                                "/api/v1/projects/**",
                                "/api/v1/me", "/api/v1/me/**",
                                "/api/v1/onboarding/**",
                                "/api/v1/invites", "/api/v1/invites/**",
                                "/api/v1/members", "/api/v1/members/**",
                                "/api/v1/roles", "/api/v1/roles/**",
                                "/api/v1/home", "/api/v1/home/**",
                                "/api/v1/messages", "/api/v1/messages/**",
                                "/api/v1/settings/**", "/api/v1/company",
                                "/error"
                        ).permitAll()
                        .anyRequest().denyAll()
                );

        return http.build();
    }

    /** CORS: only the configured frontend origin(s), with credentials (the session cookie). */
    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${securedev.web.allowed-origins}") List<String> allowedOrigins) {
        CorsConfiguration corsConfiguration = new CorsConfiguration();
        corsConfiguration.setAllowedOrigins(allowedOrigins);
        corsConfiguration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE"));
        corsConfiguration.setAllowedHeaders(List.of("Content-Type", "Accept", "If-Match", "X-XSRF-TOKEN"));
        corsConfiguration.setExposedHeaders(List.of("ETag", "Retry-After"));
        corsConfiguration.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", corsConfiguration);
        return source;
    }

    /** The same body as GlobalApiExceptionHandler: {status, error, message, path}. */
    static void writeError(HttpServletRequest request, HttpServletResponse response, HttpStatus status,
                           String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"status\":" + status.value() + ",\"error\":\"" + json(status.getReasonPhrase())
                + "\",\"message\":\"" + json(message) + "\",\"path\":\"" + json(request.getRequestURI()) + "\"}");
    }

    private static String json(String text) {
        StringBuilder escaped = new StringBuilder();
        for (char character : text.toCharArray()) {
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                default -> {
                    if (character < 0x20) {
                        escaped.append(String.format("\\u%04x", (int) character));
                    } else {
                        escaped.append(character);
                    }
                }
            }
        }
        return escaped.toString();
    }

    /** Loads the (deferred) CSRF token on every request, so the XSRF-TOKEN cookie is always set for the SPA. */
    static final class CsrfCookieFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain filterChain) throws ServletException, IOException {
            CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            if (csrfToken != null) {
                csrfToken.getToken();
            }
            filterChain.doFilter(request, response);
        }
    }
}
