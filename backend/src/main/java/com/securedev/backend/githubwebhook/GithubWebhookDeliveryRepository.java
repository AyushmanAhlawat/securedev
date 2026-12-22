package com.securedev.backend.githubwebhook;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

/** Database access for GithubWebhookDelivery. Used only by the githubwebhook module. */
public interface GithubWebhookDeliveryRepository extends TenantRepository<GithubWebhookDelivery, Long> {

    @AllCompanies("webhook de-duplication: GitHub's delivery id is global and arrives before the company is known")
    Optional<GithubWebhookDelivery> findByDeliveryId(String deliveryId);
}
