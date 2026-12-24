package com.securedev.backend.deploy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * J1/J2: with SECUREDEV_ENV=production, every {@link StartupCheck} runs BEFORE the web server starts (this lifecycle's
 * phase is lower than the server's): one FAIL and SecureDev does not start. Development runs none of them.
 */
@Component
public class ProductionStartupVerifier implements SmartLifecycle {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProductionStartupVerifier.class);

    private final DeploymentProperties deploymentProperties;
    private final List<StartupCheck> startupChecks;
    private volatile boolean running;
    private volatile List<StartupCheck.Result> lastResults = List.of();

    public ProductionStartupVerifier(DeploymentProperties deploymentProperties, List<StartupCheck> startupChecks) {
        this.deploymentProperties = deploymentProperties;
        this.startupChecks = startupChecks;
    }

    @Override
    public void start() {
        running = true;
        if (!deploymentProperties.production()) {
            LOGGER.info("Development mode: production start-up checks are not run");
            return;
        }
        List<StartupCheck.Result> results = runChecks();
        lastResults = List.copyOf(results);
        List<String> failed = results.stream().filter(result -> result.status() == StartupCheck.Status.FAIL)
                .map(StartupCheck.Result::check).distinct().toList();
        if (!failed.isEmpty()) {
            throw new IllegalStateException("Production start-up checks failed: " + String.join(", ", failed)
                    + " (see the log above and docs/deploy-checklist.md)");
        }
        LOGGER.info("Production start-up checks passed ({} checks)", results.size());
    }

    /** Every check in order; a check that throws counts as a FAIL with a fixed text. */
    List<StartupCheck.Result> runChecks() {
        List<StartupCheck.Result> results = new ArrayList<>();
        for (StartupCheck check : startupChecks.stream().sorted(Comparator.comparingInt(StartupCheck::order)).toList()) {
            try {
                results.addAll(check.run());
            } catch (RuntimeException checkFailure) {
                String name = check.getClass().getSimpleName().isEmpty() ? check.getClass().getName()
                        : check.getClass().getSimpleName();
                results.add(StartupCheck.Result.fail(name,
                        "the check could not run (" + checkFailure.getClass().getSimpleName() + ")"));
            }
        }
        for (StartupCheck.Result result : results) {
            String line = "Production check " + result.check() + ": " + result.status() + " - " + result.message();
            switch (result.status()) {
                case PASS -> LOGGER.info(line);
                case WARN -> LOGGER.warn(line);
                case FAIL -> LOGGER.error(line);
            }
        }
        return results;
    }

    public List<StartupCheck.Result> lastResults() {
        return lastResults;
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Before the web server (Integer.MAX_VALUE - 1) and before the scheduled jobs. */
    @Override
    public int getPhase() {
        return Integer.MIN_VALUE + 1000;
    }
}
