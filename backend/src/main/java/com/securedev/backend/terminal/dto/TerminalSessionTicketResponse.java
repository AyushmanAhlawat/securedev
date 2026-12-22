package com.securedev.backend.terminal.dto;

/**
 * POST /api/v1/workspaces/{id}/terminal-sessions. The ticket is shown ONCE: open
 * /api/v1/terminal/ws?ticket=... within expiresInSeconds; it works a single time.
 */
public record TerminalSessionTicketResponse(String ticket, long expiresInSeconds) {
}
