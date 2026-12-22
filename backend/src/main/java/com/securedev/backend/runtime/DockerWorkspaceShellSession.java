package com.securedev.backend.runtime;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.exception.DockerException;
import com.github.dockerjava.api.model.Frame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/** A started "docker exec -it" stream. Input goes through {@link ShellInputStream}; output to the listener. */
final class DockerWorkspaceShellSession implements WorkspaceShellSession {

    private static final Logger LOGGER = LoggerFactory.getLogger(DockerWorkspaceShellSession.class);

    private final DockerClient dockerClient;
    private final String execId;
    private final ShellInputStream shellInputStream = new ShellInputStream();
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final WorkspaceShellOutputListener workspaceShellOutputListener;
    private ResultCallback.Adapter<Frame> outputCallback;

    private DockerWorkspaceShellSession(DockerClient dockerClient, String execId,
                                        WorkspaceShellOutputListener workspaceShellOutputListener) {
        this.dockerClient = dockerClient;
        this.execId = execId;
        this.workspaceShellOutputListener = workspaceShellOutputListener;
    }

    static DockerWorkspaceShellSession start(DockerClient dockerClient, String execId, int columns, int rows,
                                             WorkspaceShellOutputListener workspaceShellOutputListener) {
        DockerWorkspaceShellSession shellSession =
                new DockerWorkspaceShellSession(dockerClient, execId, workspaceShellOutputListener);
        shellSession.outputCallback = dockerClient.execStartCmd(execId)
                .withDetach(false)
                .withTty(true)
                .withStdIn(shellSession.shellInputStream)
                .exec(shellSession.new OutputCallback());
        shellSession.resize(columns, rows);
        return shellSession;
    }

    @Override
    public void writeInput(byte[] inputBytes) {
        if (open.get()) {
            shellInputStream.enqueue(inputBytes);
        }
    }

    @Override
    public void resize(int columns, int rows) {
        if (!open.get() || columns <= 0 || rows <= 0) {
            return;
        }
        try {
            dockerClient.resizeExecCmd(execId).withSize(rows, columns).exec();
        } catch (DockerException | IllegalStateException resizeFailure) {
            // The exec may not be running yet / any more: the next resize fixes the size.
            LOGGER.debug("Terminal resize skipped ({})", resizeFailure.getClass().getSimpleName());
        }
    }

    @Override
    public boolean isOpen() {
        return open.get();
    }

    @Override
    public void close() {
        if (!open.getAndSet(false)) {
            return;
        }
        shellInputStream.close();
        // Listener FIRST: closing the Docker stream can interrupt the current (stream) thread.
        workspaceShellOutputListener.onShellClosed();
        try {
            if (outputCallback != null) {
                outputCallback.close();
            }
        } catch (IOException ioException) {
            LOGGER.debug("Shell stream did not close cleanly ({})", ioException.getClass().getSimpleName());
        }
    }

    /** Forwards output bytes; never logs them. */
    private final class OutputCallback extends ResultCallback.Adapter<Frame> {

        @Override
        public void onNext(Frame frame) {
            byte[] payload = frame.getPayload();
            if (payload != null && payload.length > 0 && open.get()) {
                workspaceShellOutputListener.onShellOutput(payload);
            }
        }

        @Override
        public void onError(Throwable streamFailure) {
            LOGGER.debug("Shell stream ended with {}", streamFailure.getClass().getSimpleName());
            DockerWorkspaceShellSession.this.close();
        }

        @Override
        public void onComplete() {
            DockerWorkspaceShellSession.this.close();
        }
    }
}
