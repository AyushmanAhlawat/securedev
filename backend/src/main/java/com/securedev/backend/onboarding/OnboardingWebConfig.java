package com.securedev.backend.onboarding;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Feature O4: which routes the onboarding gate covers. */
@Configuration
public class OnboardingWebConfig implements WebMvcConfigurer {

    private final OnboardingGate onboardingGate;

    public OnboardingWebConfig(OnboardingGate onboardingGate) {
        this.onboardingGate = onboardingGate;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(onboardingGate).addPathPatterns(
                "/api/v1/projects", "/api/v1/projects/**",
                "/api/v1/workspaces", "/api/v1/workspaces/**",
                "/api/v1/me/notifications", "/api/v1/me/notifications/**",
                "/api/v1/me/activity", "/api/v1/me/activity/**",
                "/api/v1/home");
    }
}
