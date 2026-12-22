package com.securedev.backend.projectservices;

import java.util.List;

/** The owner confirmed a services definition. Published inside the transaction; handled after commit. */
public record ProjectServicesConfirmedEvent(Long sharedProjectId, int version, List<String> images) {
}
