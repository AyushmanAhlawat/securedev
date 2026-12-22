package com.securedev.backend.config;

import com.securedev.backend.company.CompanyContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Background worker that turns default-branch pushes into notifications (git counting on the mirror).
 * Small and bounded: a full queue fails fast (TaskRejectedException) and the push is only logged.
 */
@Configuration
public class NotificationAsyncConfig {

    /** Name used with {@code @Qualifier("notificationExecutor")}. */
    public static final String NOTIFICATION_EXECUTOR = "notificationExecutor";

    @Bean(name = NOTIFICATION_EXECUTOR)
    public ThreadPoolTaskExecutor notificationExecutor(CompanyContext companyContext) {
        ThreadPoolTaskExecutor notificationExecutor = new ThreadPoolTaskExecutor();
        notificationExecutor.setCorePoolSize(2);
        notificationExecutor.setMaxPoolSize(2);
        notificationExecutor.setQueueCapacity(100);
        notificationExecutor.setThreadNamePrefix("notification-");
        // Feature O1: tasks run in the company of whoever queued them.
        notificationExecutor.setTaskDecorator(companyContext::inCurrentCompany);
        return notificationExecutor;
    }
}
