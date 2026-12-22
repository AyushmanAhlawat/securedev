package com.securedev.backend.preview;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** An open preview (in memory: previews end with a restart). Counters are counts and sizes only. */
public final class OpenPreview {

    private final PreviewGrant previewGrant;
    private final Instant openedAt;
    private final AtomicLong requestCount = new AtomicLong();
    private final AtomicLong bytesServed = new AtomicLong();
    private volatile PreviewTarget previewTarget;
    private volatile boolean closed;
    /** Open WebSockets (HMR): closed together with the preview. */
    private final Set<PreviewConnection> connections = ConcurrentHashMap.newKeySet();
    // Token bucket (requests) and the high-volume window (bytes); guarded by "this".
    private double availableTokens = -1;
    private long lastRefillNanos;
    private Instant volumeWindowStart;
    private long volumeWindowBytes;
    private boolean volumeReported;
    private volatile Instant lastActivityRecordedAt = Instant.EPOCH;

    public OpenPreview(PreviewGrant previewGrant, Instant openedAt) {
        this.previewGrant = previewGrant;
        this.openedAt = openedAt;
    }

    public PreviewGrant grant() { return previewGrant; }
    public String previewId() { return previewGrant.previewId(); }
    public Long companyId() { return previewGrant.companyId(); }
    public String workspaceId() { return previewGrant.workspaceId(); }
    public Long sharedProjectId() { return previewGrant.sharedProjectId(); }
    public int port() { return previewGrant.port(); }
    public Instant openedAt() { return openedAt; }
    public long requestCount() { return requestCount.get(); }
    public long bytesServed() { return bytesServed.get(); }
    public PreviewTarget target() { return previewTarget; }
    public boolean closed() { return closed; }

    void attachTarget(PreviewTarget newTarget) {
        this.previewTarget = newTarget;
    }

    public void recordRequest() {
        requestCount.incrementAndGet();
    }

    /** @return true exactly once per window, when the bytes served in it first pass {@code highVolumeBytes} */
    public synchronized boolean recordBytesServed(long servedBytes, Instant now, long highVolumeBytes, Duration window) {
        if (servedBytes <= 0) {
            return false;
        }
        bytesServed.addAndGet(servedBytes);
        if (volumeWindowStart == null || !now.isBefore(volumeWindowStart.plus(window))) {
            volumeWindowStart = now;
            volumeWindowBytes = 0;
            volumeReported = false;
        }
        volumeWindowBytes += servedBytes;
        if (!volumeReported && volumeWindowBytes > highVolumeBytes) {
            volumeReported = true;
            return true;
        }
        return false;
    }

    /** Token bucket: {@code burst} at once, refilled at {@code perSecond}. */
    public synchronized boolean tryAcquireRequest(int perSecond, int burst, long nowNanos) {
        if (availableTokens < 0) {
            availableTokens = burst;
            lastRefillNanos = nowNanos;
        }
        availableTokens = Math.min(burst, availableTokens + (nowNanos - lastRefillNanos) / 1e9 * perSecond);
        lastRefillNanos = nowNanos;
        if (availableTokens < 1) {
            return false;
        }
        availableTokens -= 1;
        return true;
    }

    /** @return true if activity should be recorded now (at most once per {@code every}) */
    public boolean activityDue(Instant now, Duration every) {
        Instant last = lastActivityRecordedAt;
        if (now.isBefore(last.plus(every))) {
            return false;
        }
        lastActivityRecordedAt = now;
        return true;
    }

    public void addConnection(PreviewConnection previewConnection) {
        connections.add(previewConnection);
        if (closed) {
            previewConnection.closeForPreviewEnd();
        }
    }

    public void removeConnection(PreviewConnection previewConnection) {
        connections.remove(previewConnection);
    }

    public int connectionCount() {
        return connections.size();
    }

    /** Marks it closed and ends its WebSockets. */
    void markClosed() {
        closed = true;
        List.copyOf(connections).forEach(PreviewConnection::closeForPreviewEnd);
        connections.clear();
    }

    /** One forwarded WebSocket. */
    public interface PreviewConnection {
        void closeForPreviewEnd();
    }

    @Override
    public String toString() {
        return "OpenPreview[" + previewGrant.workspaceId() + ", port " + previewGrant.port() + "]";
    }
}
