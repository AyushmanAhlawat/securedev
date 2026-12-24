package com.securedev.backend.alert;

/**
 * Feature M: the level of an inbox item, system alert or message (CRITICAL is system-made or an owner's incident
 * broadcast; IMPORTANT needs messages.important; INFO anyone). Was INFO/WARNING/CRITICAL (V13 renamed WARNING).
 */
public enum AlertSeverity {
    INFO,
    IMPORTANT,
    CRITICAL
}
