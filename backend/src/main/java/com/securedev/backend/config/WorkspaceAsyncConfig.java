package com.securedev.backend.config;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.git.GitPerformanceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Background workers that prepare workspaces (mirror refresh + local clone).
 * Bounded on purpose: a few git processes at a time, a limited queue, and when the queue is full
 * the submit fails fast (TaskRejectedException) so the workspace can be marked FAILED.
 */
@Configuration
@EnableAsync
public class WorkspaceAsyncConfig {

    /** Name used by {@code @Async("workspacePreparationExecutor")}. */
    public static final String WORKSPACE_PREPARATION_EXECUTOR = "workspacePreparationExecutor";

    @Bean(name = WORKSPACE_PREPARATION_EXECUTOR)
    public ThreadPoolTaskExecutor workspacePreparationExecutor(GitPerformanceProperties gitPerformanceProperties, CompanyContext companyContext) {
        ThreadPoolTaskExecutor workspacePreparationExecutor = new ThreadPoolTaskExecutor();
        workspacePreparationExecutor.setCorePoolSize(gitPerformanceProperties.maxConcurrentWorkspacePreparations());
        workspacePreparationExecutor.setMaxPoolSize(gitPerformanceProperties.maxConcurrentWorkspacePreparations());
        workspacePreparationExecutor.setQueueCapacity(gitPerformanceProperties.workspacePreparationQueueCapacity());
        workspacePreparationExecutor.setThreadNamePrefix("ws-prep-");
        // Feature O1: tasks run in the company of whoever queued them.
        workspacePreparationExecutor.setTaskDecorator(companyContext::inCurrentCompany);
        // Default policy = abort → TaskRejectedException when the queue is full (never run on the request thread).
        return workspacePreparationExecutor;
    }
}
