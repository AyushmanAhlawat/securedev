package com.securedev.backend.runtime;

import java.io.InputStream;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * The shell's stdin: chunks written by the WebSocket thread, read by Docker's stream thread.
 * Unlike PipedInputStream it does not break when the writing thread ends (virtual threads come and go).
 */
final class ShellInputStream extends InputStream {

    private static final byte[] END_OF_INPUT = new byte[0];
    private static final int MAX_QUEUED_CHUNKS = 256;

    private final LinkedBlockingQueue<byte[]> queuedChunks = new LinkedBlockingQueue<>(MAX_QUEUED_CHUNKS);
    private volatile boolean closed;
    private byte[] currentChunk;
    private int currentChunkOffset;

    /** Blocks while the queue is full (back-pressure on a fast paste). */
    void enqueue(byte[] inputBytes) {
        if (closed || inputBytes.length == 0) {
            return;
        }
        try {
            queuedChunks.put(inputBytes.clone());
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public int read() {
        byte[] singleByte = new byte[1];
        int readCount = read(singleByte, 0, 1);
        return readCount <= 0 ? -1 : singleByte[0] & 0xFF;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) {
        if (length == 0) {
            return 0;
        }
        if (currentChunk == null || currentChunkOffset >= currentChunk.length) {
            if (!takeNextChunk()) {
                return -1;
            }
        }
        int copiedCount = Math.min(length, currentChunk.length - currentChunkOffset);
        System.arraycopy(currentChunk, currentChunkOffset, buffer, offset, copiedCount);
        currentChunkOffset += copiedCount;
        return copiedCount;
    }

    private boolean takeNextChunk() {
        try {
            byte[] nextChunk = queuedChunks.take();
            if (nextChunk == END_OF_INPUT) {
                queuedChunks.offer(END_OF_INPUT);
                return false;
            }
            currentChunk = nextChunk;
            currentChunkOffset = 0;
            return true;
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            queuedChunks.clear();
            queuedChunks.offer(END_OF_INPUT);
        }
    }
}
