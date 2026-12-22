package com.securedev.backend.preview;

import jakarta.servlet.http.HttpServletRequest;
import org.apache.catalina.connector.Connector;
import org.springframework.boot.tomcat.TomcatWebServerFactory;

/**
 * The second Tomcat listener that serves previews (decision 1). Requests are told apart by the local port they
 * arrived on; {@link PreviewOriginFilter} answers every one of them itself, so nothing of the API (routes, session,
 * Spring Security) ever runs for the preview origin.
 */
public class PreviewListener {

    private final PreviewProperties previewProperties;
    private volatile Connector connector;

    public PreviewListener(PreviewProperties previewProperties) {
        this.previewProperties = previewProperties;
    }

    /** Called once by the web server factory customizer (only when a real server starts). */
    Connector createConnector() {
        Connector previewConnector = new Connector(TomcatWebServerFactory.DEFAULT_PROTOCOL);
        previewConnector.setPort(previewProperties.listenerPort());
        previewConnector.setProperty("address", previewProperties.listenerAddress());
        previewConnector.setXpoweredBy(false);
        previewConnector.setMaxPostSize((int) Math.min(Integer.MAX_VALUE, previewProperties.maxRequestBodyBytes()));
        this.connector = previewConnector;
        return previewConnector;
    }

    /** The port it listens on (the actual one once started; the configured one in mock-server tests). */
    public int port() {
        Connector previewConnector = connector;
        if (previewConnector != null && previewConnector.getLocalPort() > 0) {
            return previewConnector.getLocalPort();
        }
        return previewProperties.listenerPort();
    }

    public boolean isPreviewListenerRequest(HttpServletRequest httpServletRequest) {
        return httpServletRequest.getLocalPort() == port();
    }
}
