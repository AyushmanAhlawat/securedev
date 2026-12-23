package com.securedev.backend.alert;

import com.securedev.backend.alert.AlertResponses.AlertPageResponse;
import com.securedev.backend.alert.AlertResponses.UnreadAlertCountResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

/** Home dashboard: my alerts (the bell and /alerts). */
@RestController
@RequestMapping("/api/v1/me/alerts")
public class AlertController {

    private final AlertService alertService;

    public AlertController(AlertService alertService) {
        this.alertService = alertService;
    }

    @GetMapping
    public ResponseEntity<AlertPageResponse> listAlerts(@RequestParam(required = false) Long beforeId,
                                                        @RequestParam(required = false) Integer limit,
                                                        @RequestParam(defaultValue = "false") boolean unreadOnly,
                                                        @RequestParam(required = false) Set<AlertSeverity> severity) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(alertService.listMine(beforeId, limit, unreadOnly, severity));
    }

    /** Polled by the bell every minute while the page is visible: one count query, never cached. */
    @GetMapping("/unread-count")
    public ResponseEntity<UnreadAlertCountResponse> unreadCount() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(alertService.unreadCountMine());
    }

    @PostMapping("/{alertId}/read")
    public UnreadAlertCountResponse markRead(@PathVariable Long alertId) {
        return alertService.markRead(alertId);
    }

    @PostMapping("/read-all")
    public UnreadAlertCountResponse markAllRead() {
        return alertService.markAllRead();
    }
}
