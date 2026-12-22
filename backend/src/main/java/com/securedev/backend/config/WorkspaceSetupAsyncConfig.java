package com.securedev.backend.config;

import com.securedev.backend.company.CompanyContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Workspace setup commands (Feature I3): long-running (npm install …), so a pool of their own, bounded. */
@Configuration
public class WorkspaceSetupAsyncConfig {

    public static final String WORKSPACE_SETUP_EXECUTOR = "workspaceSetupExecutor";

    @Bean(name = WORKSPACE_SETUP_EXECUTOR)
    public TaskExecutor workspaceSetupExecutor(CompanyContext companyContext) {
        ThreadPoolTaskExecutor workspaceSetupExecutor = new ThreadPoolTaskExecutor();
        workspaceSetupExecutor.setCorePoolSize(2);
        workspaceSetupExecutor.setMaxPoolSize(2);
        workspaceSetupExecutor.setQueueCapacity(50);
        workspaceSetupExecutor.setThreadNamePrefix("workspace-setup-");
        // Feature O1: tasks run in the company of whoever queued them.
        workspaceSetupExecutor.setTaskDecorator(companyContext::inCurrentCompany);
        workspaceSetupExecutor.initialize();
        return workspaceSetupExecutor;
    }
}
