package com.securedev.backend.githubwebhook;

import com.securedev.backend.audit.AuditEvent;
import com.securedev.backend.audit.AuditEventRepository;
import com.securedev.backend.audit.AuditEventType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The webhook endpoint as GitHub calls it: no session, no CSRF token, only the HMAC signature.
 * Not @Transactional: the delivery must really commit so the AFTER_COMMIT listener runs.
 * The worker is mocked here (its routing is covered by GithubWebhookProcessingServiceImplTest).
 */
@SpringBootTest
@AutoConfigureMockMvc
class GithubWebhookApiTest {

    @Autowired
    private com.securedev.backend.company.TestTenants testTenants;

    private static final String WEBHOOK_PATH = "/api/v1/github/webhooks";
    private static final byte[] PUSH_BODY =
            "{\"ref\":\"refs/heads/main\",\"repository\":{\"full_name\":\"acme/app\"},\"installation\":{\"id\":5}}"
                    .getBytes(StandardCharsets.UTF_8);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GithubWebhookDeliveryRepository githubWebhookDeliveryRepository;

    @Autowired
    private AuditEventRepository auditEventRepository;

    @MockitoBean
    private GithubWebhookProcessingService githubWebhookProcessingService;

    @Test
    void unsignedOrBadlySignedDeliveryIs401AndAudited() throws Exception {
        String deliveryId = newDeliveryId();
        String unsignedResponse = sendWebhook(PUSH_BODY, null, deliveryId, "push")
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        sendWebhook(PUSH_BODY, GithubWebhookTestSigner.signatureHeaderFor(PUSH_BODY, "wrong-secret"), deliveryId, "push")
                .andExpect(status().isUnauthorized());

        assertFalse(unsignedResponse.contains("acme/app"), "response must not echo the payload");
        assertTrue(githubWebhookDeliveryRepository.findByDeliveryId(deliveryId).isEmpty(), "nothing saved");
        verify(githubWebhookProcessingService, never()).processDelivery(any());

        List<AuditEvent> rejectedAuditEvents = testTenants.allRows(AuditEvent.class).stream()
                .filter(auditEvent -> auditEvent.getAuditEventType() == AuditEventType.GITHUB_WEBHOOK_REJECTED)
                .filter(auditEvent -> auditEvent.getAuditTargetDescription().contains(deliveryId))
                .toList();
        assertEquals(List.of("missing signature (delivery " + deliveryId + ")",
                        "invalid signature (delivery " + deliveryId + ")"),
                rejectedAuditEvents.stream().map(AuditEvent::getAuditTargetDescription).toList());
        rejectedAuditEvents.forEach(auditEvent -> {
            assertEquals(null, auditEvent.getActorUserAccountId());
            assertFalse(auditEvent.getAuditTargetDescription().contains("sha256"), "no signature in the audit log");
            assertFalse(auditEvent.getAuditTargetDescription().contains("acme"), "no payload in the audit log");
        });
    }

    @Test
    void signedPingIs200AndSavesNothing() throws Exception {
        byte[] pingBody = "{\"zen\":\"Keep it logically awesome.\"}".getBytes(StandardCharsets.UTF_8);
        String deliveryId = newDeliveryId();
        sendSignedWebhook(pingBody, deliveryId, "ping").andExpect(status().isOk());
        assertTrue(githubWebhookDeliveryRepository.findByDeliveryId(deliveryId).isEmpty());
        verify(githubWebhookProcessingService, never()).processDelivery(any());
    }

    /** No session and no CSRF token: GitHub has neither. */
    @Test
    void signedPushIs202SavedOnceAndProcessedOnceEvenWhenRedelivered() throws Exception {
        String deliveryId = newDeliveryId();
        String acceptedResponse = sendSignedWebhook(PUSH_BODY, deliveryId, "push")
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        sendSignedWebhook(PUSH_BODY, deliveryId, "push").andExpect(status().isOk()); // GitHub "Redeliver"

        GithubWebhookDelivery githubWebhookDelivery =
                githubWebhookDeliveryRepository.findByDeliveryId(deliveryId).orElseThrow();
        assertEquals("push", githubWebhookDelivery.getEventType());
        assertEquals(GithubWebhookDeliveryStatus.RECEIVED, githubWebhookDelivery.getStatus()); // worker is mocked
        assertEquals(1, testTenants.allRows(GithubWebhookDelivery.class).stream()
                .filter(delivery -> delivery.getDeliveryId().equals(deliveryId)).count());
        verify(githubWebhookProcessingService, times(1)).processDelivery(argThat(receivedEvent ->
                receivedEvent.deliveryId().equals(deliveryId) && receivedEvent.eventType().equals("push")));
        assertFalse(acceptedResponse.contains(deliveryId) || acceptedResponse.contains("acme"), "never echo input");
    }

    @Test
    void oversizedPayloadIs413BeforeAnythingElse() throws Exception {
        byte[] oversizedBody = new byte[1_048_577];
        String deliveryId = newDeliveryId();
        sendWebhook(oversizedBody, null, deliveryId, "push").andExpect(status().isPayloadTooLarge());
        sendSignedWebhook(oversizedBody, deliveryId, "push").andExpect(status().isPayloadTooLarge());
        assertTrue(githubWebhookDeliveryRepository.findByDeliveryId(deliveryId).isEmpty());
        assertTrue(testTenants.allRows(AuditEvent.class).stream().noneMatch(auditEvent ->
                String.valueOf(auditEvent.getAuditTargetDescription()).contains(deliveryId)), "413 is not audited");
    }

    @Test
    void badDeliveryOrEventHeadersAre400() throws Exception {
        sendSignedWebhook(PUSH_BODY, null, "push").andExpect(status().isBadRequest());
        sendSignedWebhook(PUSH_BODY, "../../etc", "push").andExpect(status().isBadRequest());
        sendSignedWebhook(PUSH_BODY, "a".repeat(65), "push").andExpect(status().isBadRequest());
        sendSignedWebhook(PUSH_BODY, newDeliveryId(), null).andExpect(status().isBadRequest());
        sendSignedWebhook(PUSH_BODY, newDeliveryId(), "Push").andExpect(status().isBadRequest());
        sendSignedWebhook(PUSH_BODY, newDeliveryId(), "push;drop").andExpect(status().isBadRequest());
        sendSignedWebhook(PUSH_BODY, newDeliveryId(), "p".repeat(65)).andExpect(status().isBadRequest());
        verify(githubWebhookProcessingService, never()).processDelivery(any());
    }

    /** permitAll + CSRF exemption cover exactly the webhook path, nothing below or next to it. */
    @Test
    void onlyTheExactWebhookPathIsOpen() throws Exception {
        for (String neighbourPath : List.of(WEBHOOK_PATH + "/extra", "/api/v1/github/webhooks-old")) {
            int neighbourStatus = mockMvc.perform(post(neighbourPath)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PUSH_BODY)
                            .header("X-Hub-Signature-256", GithubWebhookTestSigner.signatureHeaderFor(PUSH_BODY))
                            .header("X-GitHub-Delivery", newDeliveryId())
                            .header("X-GitHub-Event", "push"))
                    .andReturn().getResponse().getStatus();
            assertTrue(neighbourStatus == 401 || neighbourStatus == 403,
                    neighbourPath + " must not be open (was " + neighbourStatus + ")");
        }
    }

    private ResultActions sendSignedWebhook(byte[] rawRequestBody, String deliveryId, String eventType) throws Exception {
        return sendWebhook(rawRequestBody, GithubWebhookTestSigner.signatureHeaderFor(rawRequestBody), deliveryId, eventType);
    }

    private ResultActions sendWebhook(byte[] rawRequestBody, String signatureHeaderValue, String deliveryId,
                                      String eventType) throws Exception {
        MockHttpServletRequestBuilder webhookRequest = post(WEBHOOK_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(rawRequestBody);
        if (signatureHeaderValue != null) {
            webhookRequest.header("X-Hub-Signature-256", signatureHeaderValue);
        }
        if (deliveryId != null) {
            webhookRequest.header("X-GitHub-Delivery", deliveryId);
        }
        if (eventType != null) {
            webhookRequest.header("X-GitHub-Event", eventType);
        }
        return mockMvc.perform(webhookRequest);
    }

    private static String newDeliveryId() {
        return UUID.randomUUID().toString();
    }
}
