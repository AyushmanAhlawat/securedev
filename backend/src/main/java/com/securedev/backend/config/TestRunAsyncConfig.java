package com.securedev.backend.config;

import com.securedev.backend.company.CompanyContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Feature T: workspace test runs (long-running, like setup) get a bounded pool of their own. */
@Configuration
public class TestRunAsyncConfig {

    public static final String TEST_RUN_EXECUTOR = "testRunExecutor";

    @Bean(name = TEST_RUN_EXECUTOR)
    public TaskExecutor testRunExecutor(CompanyContext companyContext) {
        ThreadPoolTaskExecutor testRunExecutor = new ThreadPoolTaskExecutor();
        testRunExecutor.setCorePoolSize(2);
        testRunExecutor.setMaxPoolSize(2);
        testRunExecutor.setQueueCapacity(20);
        testRunExecutor.setThreadNamePrefix("test-run-");
        // Feature O1: tasks run in the company of whoever queued them.
        testRunExecutor.setTaskDecorator(companyContext::inCurrentCompany);
        testRunExecutor.initialize();
        return testRunExecutor;
    }
}
