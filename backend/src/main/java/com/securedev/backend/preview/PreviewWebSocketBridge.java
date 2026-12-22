package com.securedev.backend.preview;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/** A preview WebSocket (e.g. HMR): browser ⇄ backend ⇄ preview gateway ⇄ dev server. */
public interface PreviewWebSocketBridge {

    void bridge(HttpServletRequest request, HttpServletResponse response, OpenPreview openPreview,
                PreviewTarget previewTarget, PreviewGatewayEndpoint previewGatewayEndpoint) throws IOException;
}
