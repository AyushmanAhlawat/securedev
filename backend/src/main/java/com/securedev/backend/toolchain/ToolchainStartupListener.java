package com.securedev.backend.toolchain;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Installs cut short by a restart will never finish: mark them FAILED (owners can retry with a PUT). */
@Component
public class ToolchainStartupListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(ToolchainStartupListener.class);

    private final ToolchainInstallService toolchainInstallService;

    public ToolchainStartupListener(ToolchainInstallService toolchainInstallService) {
        this.toolchainInstallService = toolchainInstallService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        int failedInstallCount = toolchainInstallService.failInterruptedToolchainInstalls();
        if (failedInstallCount > 0) {
            LOGGER.info("Marked {} interrupted toolchain install(s) as FAILED", failedInstallCount);
        }
    }
}
