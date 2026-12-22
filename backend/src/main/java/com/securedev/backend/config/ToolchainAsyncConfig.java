package com.securedev.backend.config;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.toolchain.ToolchainProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Background workers that run the mise installer container. Bounded: a few installs at a time, a small
 * queue, and a full queue fails fast (TaskRejectedException) so the install can be marked FAILED.
 */
@Configuration
public class ToolchainAsyncConfig {

    /** Name used with {@code @Qualifier("toolchainInstallExecutor")}. */
    public static final String TOOLCHAIN_INSTALL_EXECUTOR = "toolchainInstallExecutor";

    @Bean(name = TOOLCHAIN_INSTALL_EXECUTOR)
    public ThreadPoolTaskExecutor toolchainInstallExecutor(ToolchainProperties toolchainProperties, CompanyContext companyContext) {
        ThreadPoolTaskExecutor toolchainInstallExecutor = new ThreadPoolTaskExecutor();
        toolchainInstallExecutor.setCorePoolSize(toolchainProperties.maxConcurrentInstalls());
        toolchainInstallExecutor.setMaxPoolSize(toolchainProperties.maxConcurrentInstalls());
        toolchainInstallExecutor.setQueueCapacity(toolchainProperties.installQueueCapacity());
        toolchainInstallExecutor.setThreadNamePrefix("toolchain-install-");
        // Feature O1: tasks run in the company of whoever queued them.
        toolchainInstallExecutor.setTaskDecorator(companyContext::inCurrentCompany);
        return toolchainInstallExecutor;
    }
}
