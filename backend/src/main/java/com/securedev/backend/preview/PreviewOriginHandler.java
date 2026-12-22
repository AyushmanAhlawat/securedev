package com.securedev.backend.preview;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/** Answers every request that arrives on the preview listener. */
public interface PreviewOriginHandler {

    void handle(HttpServletRequest httpServletRequest, HttpServletResponse httpServletResponse) throws IOException;
}
