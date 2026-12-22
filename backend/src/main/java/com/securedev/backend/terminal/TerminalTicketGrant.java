package com.securedev.backend.terminal;

/** What a redeemed ticket allows: ONE terminal for this user in this workspace. */
public record TerminalTicketGrant(Long companyId, Long userAccountId, String workspaceId, Long sharedProjectId) {
}
