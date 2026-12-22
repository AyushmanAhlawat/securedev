package com.securedev.backend.terminal;

import com.securedev.backend.runtime.WorkspaceShellSession;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The gate holds input until the shell printed (then settled) or the fallback passed; bounded; in order. */
class TerminalInputGateTest {

    private static final class RecordingShell implements WorkspaceShellSession {
        final ByteArrayOutputStream received = new ByteArrayOutputStream();

        @Override
        public synchronized void writeInput(byte[] inputBytes) {
            received.writeBytes(inputBytes);
        }

        synchronized String receivedText() {
            return received.toString(StandardCharsets.UTF_8);
        }

        @Override
        public void resize(int columns, int rows) {
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void close() {
        }
    }

    @Test
    void inputWaitsForThePromptThenFlowsInOrder() throws Exception {
        TerminalInputGate terminalInputGate = new TerminalInputGate(1024);
        RecordingShell recordingShell = new RecordingShell();
        assertTrue(terminalInputGate.offerInput("a\n".getBytes(StandardCharsets.UTF_8)), "before the shell exists");
        terminalInputGate.attachShell(recordingShell);
        assertTrue(terminalInputGate.offerInput("b\n".getBytes(StandardCharsets.UTF_8)));
        assertEquals("", recordingShell.receivedText(), "nothing before the shell printed");

        terminalInputGate.onShellOutput();
        awaitReady(terminalInputGate);
        terminalInputGate.offerInput("c\n".getBytes(StandardCharsets.UTF_8));

        assertEquals("a\nb\nc\n", recordingShell.receivedText());
    }

    @Test
    void aSilentShellStillGetsItsInputAfterTheFallback() throws Exception {
        TerminalInputGate terminalInputGate = new TerminalInputGate(1024);
        RecordingShell recordingShell = new RecordingShell();
        terminalInputGate.attachShell(recordingShell);
        terminalInputGate.offerInput("x".getBytes(StandardCharsets.UTF_8));

        awaitReady(terminalInputGate);
        assertEquals("x", recordingShell.receivedText());
    }

    @Test
    void theBufferIsBoundedAndAClosedGateForgetsEverything() {
        TerminalInputGate terminalInputGate = new TerminalInputGate(8);
        assertTrue(terminalInputGate.offerInput(new byte[8]));
        assertFalse(terminalInputGate.offerInput(new byte[1]), "over the limit: the caller closes the terminal");

        RecordingShell recordingShell = new RecordingShell();
        terminalInputGate.close();
        terminalInputGate.attachShell(recordingShell);
        terminalInputGate.onShellOutput();
        assertEquals("", recordingShell.receivedText());
    }

    private static void awaitReady(TerminalInputGate terminalInputGate) throws InterruptedException {
        for (int attempt = 0; attempt < 100 && !terminalInputGate.isReady(); attempt++) {
            Thread.sleep(50);
        }
        assertTrue(terminalInputGate.isReady());
    }
}
