package com.securedev.backend.runtime;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A shell for tests: echoes every input chunk back as output; records resizes. Input "exit\n" behaves like
 * bash: prints "logout" and ends on ANOTHER thread (as Docker's stream thread does).
 */
public class FakeEchoShellSession implements WorkspaceShellSession {

    private final WorkspaceShellOutputListener workspaceShellOutputListener;
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final List<String> resizes = new CopyOnWriteArrayList<>();
    /** Like bash on a fresh TTY: input arriving before it is set up is discarded. */
    private final AtomicBoolean started = new AtomicBoolean(true);
    private final List<String> discardedInputs = new CopyOnWriteArrayList<>();

    public FakeEchoShellSession(WorkspaceShellOutputListener workspaceShellOutputListener) {
        this.workspaceShellOutputListener = workspaceShellOutputListener;
    }

    /**
     * A shell that needs startupDelay to come up: input written earlier is DISCARDED (as bash does when it sets
     * up the terminal), then it prints a "$ " prompt and echoes like the normal fake.
     */
    public static FakeEchoShellSession startingSlowly(WorkspaceShellOutputListener workspaceShellOutputListener,
                                                      java.time.Duration startupDelay) {
        FakeEchoShellSession slowShell = new FakeEchoShellSession(workspaceShellOutputListener);
        slowShell.started.set(false);
        Thread.ofPlatform().start(() -> {
            try {
                Thread.sleep(startupDelay);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            slowShell.started.set(true);
            workspaceShellOutputListener.onShellOutput("$ ".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });
        return slowShell;
    }

    @Override
    public void writeInput(byte[] inputBytes) {
        if (!open.get()) {
            return;
        }
        if (!started.get()) {
            discardedInputs.add(new String(inputBytes, java.nio.charset.StandardCharsets.UTF_8));
            return;
        }
        workspaceShellOutputListener.onShellOutput(inputBytes.clone());
        if (new String(inputBytes, java.nio.charset.StandardCharsets.UTF_8).endsWith("exit\n")) {
            workspaceShellOutputListener.onShellOutput("logout\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Thread.ofPlatform().start(this::close);
        }
    }

    @Override
    public void resize(int columns, int rows) {
        resizes.add(columns + "x" + rows);
    }

    @Override
    public boolean isOpen() {
        return open.get();
    }

    @Override
    public void close() {
        if (open.getAndSet(false)) {
            workspaceShellOutputListener.onShellClosed();
        }
    }

    public List<String> discardedInputs() {
        return List.copyOf(discardedInputs);
    }

    public List<String> resizes() {
        return List.copyOf(resizes);
    }
}
