package com.securedev.backend.preview;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Keeps the two origins apart (decision 1): everything on the preview listener is answered by the preview handler
 * and never reaches the API; a preview host name on the API listener gets the fixed 404.
 */
@Component
public class PreviewOriginFilter implements Filter {

    private final PreviewListener previewListener;
    private final PreviewOrigins previewOrigins;
    private final PreviewOriginHandler previewOriginHandler;

    public PreviewOriginFilter(PreviewListener previewListener, PreviewOrigins previewOrigins,
                               PreviewOriginHandler previewOriginHandler) {
        this.previewListener = previewListener;
        this.previewOrigins = previewOrigins;
        this.previewOriginHandler = previewOriginHandler;
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain filterChain)
            throws IOException, ServletException {
        HttpServletRequest httpServletRequest = (HttpServletRequest) servletRequest;
        HttpServletResponse httpServletResponse = (HttpServletResponse) servletResponse;
        if (previewListener.isPreviewListenerRequest(httpServletRequest)) {
            previewOriginHandler.handle(httpServletRequest, httpServletResponse);
            return;
        }
        if (previewOrigins.isPreviewHost(httpServletRequest.getServerName())) {
            PreviewPages.notFound(httpServletResponse);
            return;
        }
        filterChain.doFilter(servletRequest, servletResponse);
    }
}
