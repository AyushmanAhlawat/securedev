package com.securedev.backend.invite;

import com.securedev.backend.invite.InviteResponses.AcceptInviteRequest;
import com.securedev.backend.invite.InviteResponses.AcceptInviteResponse;
import com.securedev.backend.invite.InviteResponses.CreateInviteRequest;
import com.securedev.backend.invite.InviteResponses.InviteLookupResponse;
import com.securedev.backend.invite.InviteResponses.InviteResponse;
import com.securedev.backend.invite.InviteResponses.TokenRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Feature O3: invites. The token travels only in request BODIES (lookup, accept), never in a URL the server receives,
 * so it never lands in access logs.
 */
@RestController
@RequestMapping("/api/v1/invites")
public class InviteController {

    private final InviteService inviteService;

    public InviteController(InviteService inviteService) {
        this.inviteService = inviteService;
    }

    @PostMapping
    public ResponseEntity<InviteResponse> createInvite(@RequestBody CreateInviteRequest request,
                                                       HttpServletRequest httpRequest) {
        return ResponseEntity.status(201).body(inviteService.createInvite(request, httpRequest));
    }

    @GetMapping
    public List<InviteResponse> listInvites() {
        return inviteService.listInvites();
    }

    @PostMapping("/{inviteId}/resend")
    public InviteResponse resendInvite(@PathVariable Long inviteId) {
        return inviteService.resendInvite(inviteId);
    }

    @DeleteMapping("/{inviteId}")
    public ResponseEntity<Void> revokeInvite(@PathVariable Long inviteId) {
        inviteService.revokeInvite(inviteId);
        return ResponseEntity.noContent().build();
    }

    /** Public: the invite page asks what the link is for. */
    @PostMapping("/lookup")
    public ResponseEntity<InviteLookupResponse> lookup(@RequestBody TokenRequest request,
                                                       HttpServletRequest httpRequest) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(inviteService.lookup(request == null ? null : request.token(), httpRequest));
    }

    /** Public: accept; the authenticator is set up next (POST /api/v1/auth/totp/enrol, then /confirm). */
    @PostMapping("/accept")
    public AcceptInviteResponse accept(@RequestBody AcceptInviteRequest request, HttpServletRequest httpRequest) {
        return inviteService.accept(request, httpRequest);
    }
}
