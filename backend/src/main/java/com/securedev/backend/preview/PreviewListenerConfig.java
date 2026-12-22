package com.securedev.backend.preview;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Feature I4: the preview listener and the filter that keeps the two origins apart. */
@Configuration
public class PreviewListenerConfig {

    @Bean
    public PreviewListener previewListener(PreviewProperties previewProperties) {
        return new PreviewListener(previewProperties);
    }

    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> previewListenerCustomizer(
            PreviewListener previewListener, PreviewProperties previewProperties) {
        return tomcatServletWebServerFactory -> {
            if (previewProperties.listenerPort() != 0 && previewProperties.listenerPort() == tomcatServletWebServerFactory.getPort()) {
                throw new IllegalStateException("securedev.preview.listener-port must differ from server.port");
            }
            tomcatServletWebServerFactory.addAdditionalConnectors(previewListener.createConnector());
        };
    }

    /** First of all filters: preview requests never reach the API's filters, session or Spring Security. */
    @Bean
    public FilterRegistrationBean<PreviewOriginFilter> previewOriginFilterRegistration(PreviewOriginFilter previewOriginFilter) {
        FilterRegistrationBean<PreviewOriginFilter> registration = new FilterRegistrationBean<>(previewOriginFilter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.addUrlPatterns("/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
        registration.setAsyncSupported(true);
        return registration;
    }
}
