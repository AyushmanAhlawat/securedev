package com.securedev.backend.githubwebhook;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class GithubWebhookDeliveryServiceImpl implements GithubWebhookDeliveryService {

    private final GithubWebhookDeliveryRepository githubWebhookDeliveryRepository;
    private final ApplicationEventPublisher applicationEventPublisher;
    /** Explicit transaction, so a duplicate-key failure rolls back cleanly and can be answered with 200. */
    private final TransactionTemplate transactionTemplate;

    public GithubWebhookDeliveryServiceImpl(GithubWebhookDeliveryRepository githubWebhookDeliveryRepository,
                                            ApplicationEventPublisher applicationEventPublisher,
                                            PlatformTransactionManager transactionManager) {
        this.githubWebhookDeliveryRepository = githubWebhookDeliveryRepository;
        this.applicationEventPublisher = applicationEventPublisher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public boolean recordDelivery(String deliveryId, String eventType, byte[] rawRequestBody) {
        if (githubWebhookDeliveryRepository.findByDeliveryId(deliveryId).isPresent()) {
            return false;
        }
        try {
            transactionTemplate.executeWithoutResult(transactionStatus -> {
                githubWebhookDeliveryRepository.saveAndFlush(new GithubWebhookDelivery(deliveryId, eventType));
                // Delivered to GithubWebhookEventListener only if this transaction commits.
                applicationEventPublisher.publishEvent(
                        new GithubWebhookReceivedEvent(deliveryId, eventType, rawRequestBody));
            });
            return true;
        } catch (DataIntegrityViolationException duplicateDeliveryId) {
            return false; // same delivery arrived twice at the same moment: the unique key let only one in
        }
    }
}
