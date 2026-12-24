package com.securedev.backend.message;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Feature M: messages are kept securedev.messages.retention, 1 year by default (daily at 03:55). */
@Component
public class MessageRetentionJob {

    private static final Logger LOGGER = LoggerFactory.getLogger(MessageRetentionJob.class);

    private final MessageService messageService;

    public MessageRetentionJob(MessageService messageService) {
        this.messageService = messageService;
    }

    @Scheduled(cron = "0 55 3 * * *")
    public void deleteExpiredMessages() {
        int deleted = messageService.deleteExpired();
        if (deleted > 0) {
            LOGGER.info("Deleted {} message(s) past their retention", deleted);
        }
    }
}
