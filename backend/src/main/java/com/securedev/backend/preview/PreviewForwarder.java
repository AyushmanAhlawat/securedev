package com.securedev.backend.preview;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/** Serves an authorised preview-origin request from the workspace's dev server (HTTP and WebSocket). */
public interface PreviewForwarder {

    void forward(HttpServletRequest request, HttpServletResponse response, OpenPreview openPreview) throws IOException;
}
