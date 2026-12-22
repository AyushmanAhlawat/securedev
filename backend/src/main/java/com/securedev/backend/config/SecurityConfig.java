package com.securedev.backend.config;

import com.securedev.backend.githubwebhook.GithubWebhookController;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http)
            throws Exception {

        http
                .csrf(csrf -> csrf
                        .ignoringRequestMatchers(
                                // Exactly this path: GitHub has no session/CSRF token; the HMAC signature protects it.
                                GithubWebhookController.GITHUB_WEBHOOK_PATH,
                                "/api/v1/github/connect",
                                "/api/v1/github/callback",
                                "/api/v1/workspaces",
                                "/api/v1/workspaces/**",
                                "/api/v1/projects",      // NEW
                                "/api/v1/projects/**",   // NEW
                                "/api/v1/me/**"          // Feature K: same session check in code as the routes above
                        )
                )
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                GithubWebhookController.GITHUB_WEBHOOK_PATH,
                                // Exactly this path: the one-time ticket is the authentication (checked at handshake).
                                TerminalWebSocketConfig.TERMINAL_WEBSOCKET_PATH,
                                "/api/v1/github/connect",
                                "/api/v1/github/callback",
                                "/api/v1/workspaces",
                                "/api/v1/workspaces/**",
                                "/api/v1/users/me",
                                "/api/v1/projects",      // NEW
                                "/api/v1/projects/**",   // NEW
                                "/api/v1/me/**",         // Feature K: notifications (session checked in code, 401)
                                "/error"
                        ).permitAll()
                        .anyRequest().authenticated()
                );

        return http.build();
    }
}