package com.securedev.backend.deploy;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class HostCommandRunnerImpl implements HostCommandRunner {

    private static final int MAX_OUTPUT_BYTES = 16 * 1024;

    @Override
    public HostCommandResult run(List<String> command, Duration timeout) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            process.getOutputStream().close();
            byte[] output;
            try (InputStream standardOutput = process.getInputStream()) {
                output = standardOutput.readNBytes(MAX_OUTPUT_BYTES);
            }
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return new HostCommandResult(-1, "timed out");
            }
            return new HostCommandResult(process.exitValue(), new String(output, StandardCharsets.UTF_8));
        } catch (IOException notRunnable) {
            return new HostCommandResult(-1, "could not run " + command.getFirst());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new HostCommandResult(-1, "interrupted");
        }
    }
}
