package com.securedev.backend.alert;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** System alerts are kept securedev.alerts.retention, 90 days by default (daily at 03:45). */
@Component
public class AlertRetentionJob {

    private static final Logger LOGGER = LoggerFactory.getLogger(AlertRetentionJob.class);

    private final AlertService alertService;

    public AlertRetentionJob(AlertService alertService) {
        this.alertService = alertService;
    }

    @Scheduled(cron = "0 45 3 * * *")
    public void deleteExpiredAlerts() {
        int deleted = alertService.deleteExpired();
        if (deleted > 0) {
            LOGGER.info("Deleted {} system alert(s) past their retention", deleted);
        }
    }
}
