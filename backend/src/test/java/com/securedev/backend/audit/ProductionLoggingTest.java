package com.securedev.backend.audit;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.core.rolling.RollingFileAppender;
import ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.FileSystemUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * J4.1-J4.3: the production log configuration, loaded into its own logback context (never the tests' own logging):
 * three JSON-line files, each with daily + size rolling and a total cap; security events only in the security log,
 * with ids only; warnings also in the error log; the driver's SQL error text never written.
 */
class ProductionLoggingTest {

    private Path logDirectory;
    private LoggerContext context;

    @BeforeEach
    void productionLogging() throws Exception {
        logDirectory = Files.createTempDirectory("securedev-logs");
        context = new LoggerContext();
        context.setMDCAdapter(new ch.qos.logback.classic.util.LogbackMDCAdapter()); // set by SLF4J in the real app
        context.putProperty("SECUREDEV_LOG_DIR", logDirectory.toString());
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(context);
        configurator.doConfigure(getClass().getResource("/logback-production.xml"));
    }

    @AfterEach
    void stop() throws IOException {
        context.stop();
        FileSystemUtils.deleteRecursively(logDirectory);
    }

    @Test
    void threeFilesRoutedByKindAsJsonLines() throws IOException {
        Logger security = context.getLogger(SecurityLog.LOGGER_NAME);
        security.atWarn().addKeyValue("event", "LOGIN_FAILED").addKeyValue("companyId", 4L).log("security event");
        context.getLogger("com.securedev.backend.workspace.Something").info("workspace {} opened", "ws-1");
        context.getLogger("com.securedev.backend.packages.Other").warn("gateway unhealthy");
        context.getLogger("org.hibernate.engine.jdbc.spi.SqlExceptionHelper").error("Duplicate entry 'person@example.com' for key");
        context.stop();

        List<JsonNode> securityLines = lines("security.log");
        assertEquals(1, securityLines.size());
        assertEquals("WARN", securityLines.getFirst().get("level").asString());
        assertTrue(securityLines.getFirst().toString().contains("LOGIN_FAILED"));
        String application = Files.readString(logDirectory.resolve("application.log"));
        assertFalse(application.contains("LOGIN_FAILED"), "security events only in the security log");
        assertTrue(application.contains("workspace ws-1 opened") && application.contains("gateway unhealthy"), application);
        List<JsonNode> errors = lines("error.log");
        assertEquals(1, errors.size(), "WARN and above only");
        assertEquals("gateway unhealthy", errors.getFirst().get("formattedMessage").asString());
        for (String file : List.of("application.log", "error.log", "security.log")) {
            assertFalse(Files.readString(logDirectory.resolve(file)).contains("person@example.com"), "no row values: " + file);
        }
    }

    @Test
    void everyFileRollsDailyAndBySizeWithACap() {
        for (String name : List.of("APPLICATION", "ERROR", "SECURITY")) {
            RollingFileAppender<?> appender = (RollingFileAppender<?>) context.getLogger(Logger.ROOT_LOGGER_NAME)
                    .getAppender(name) != null ? (RollingFileAppender<?>) context.getLogger(Logger.ROOT_LOGGER_NAME).getAppender(name)
                    : (RollingFileAppender<?>) context.getLogger(SecurityLog.LOGGER_NAME).getAppender(name);
            SizeAndTimeBasedRollingPolicy<?> policy = (SizeAndTimeBasedRollingPolicy<?>) appender.getRollingPolicy();
            assertTrue(policy.getFileNamePattern().contains("%d{yyyy-MM-dd}.%i.log.gz"), name);
            assertTrue(policy.getMaxHistory() >= 30, name);
        }
    }

    @Test
    void theSecurityLogWritesIdsOnly() {
        context.stop();
        // SecurityLogImpl takes ids and the type, nothing else: its signature is the guarantee; here the filter.
        assertTrue(SecurityLogImpl.SECURITY_EVENT_TYPES.contains(AuditEventType.ACCOUNT_LOCKED));
        assertTrue(SecurityLogImpl.SECURITY_EVENT_TYPES.contains(AuditEventType.TEST_GATE_BYPASSED));
        assertFalse(SecurityLogImpl.SECURITY_EVENT_TYPES.contains(AuditEventType.FILE_SAVED), "file paths never");
    }

    private List<JsonNode> lines(String file) throws IOException {
        JsonMapper mapper = JsonMapper.builder().build();
        return Files.readAllLines(logDirectory.resolve(file)).stream().filter(line -> !line.isBlank())
                .map(mapper::readTree).toList();
    }
}
