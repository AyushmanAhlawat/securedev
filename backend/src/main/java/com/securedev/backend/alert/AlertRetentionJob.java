package com.securedev.backend.alert;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Alerts are kept 90 days (daily at 03:45). */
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
            LOGGER.info("Deleted {} alert(s) older than 90 days", deleted);
        }
    }
}
