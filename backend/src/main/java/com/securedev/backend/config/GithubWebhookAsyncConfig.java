package com.securedev.backend.config;

import com.securedev.backend.company.CompanyContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Background workers for GitHub webhook deliveries, separate from workspace preparation so a burst of
 * pushes can never delay members opening workspaces (and the other way round).
 * Bounded: when the queue is full the submit fails fast and the delivery is marked FAILED.
 */
@Configuration
public class GithubWebhookAsyncConfig {

    /** Name used by {@code @Async("githubWebhookExecutor")}. */
    public static final String GITHUB_WEBHOOK_EXECUTOR = "githubWebhookExecutor";

    private static final int GITHUB_WEBHOOK_WORKER_COUNT = 2;
    private static final int GITHUB_WEBHOOK_QUEUE_CAPACITY = 100;

    @Bean(name = GITHUB_WEBHOOK_EXECUTOR)
    public ThreadPoolTaskExecutor githubWebhookExecutor(CompanyContext companyContext) {
        ThreadPoolTaskExecutor githubWebhookExecutor = new ThreadPoolTaskExecutor();
        githubWebhookExecutor.setCorePoolSize(GITHUB_WEBHOOK_WORKER_COUNT);
        githubWebhookExecutor.setMaxPoolSize(GITHUB_WEBHOOK_WORKER_COUNT);
        githubWebhookExecutor.setQueueCapacity(GITHUB_WEBHOOK_QUEUE_CAPACITY);
        githubWebhookExecutor.setThreadNamePrefix("gh-webhook-");
        // Feature O1: tasks run in the company of whoever queued them.
        githubWebhookExecutor.setTaskDecorator(companyContext::inCurrentCompany);
        // Default policy = abort → TaskRejectedException when the queue is full (never run on the request thread).
        return githubWebhookExecutor;
    }
}
