package com.securedev.backend.web;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** J2.4: the client address is fixed before anything else (security chain, rate limits, audits) reads it. */
@Configuration
public class WebConfig {

    @Bean
    public FilterRegistrationBean<ClientAddressFilter> clientAddressFilter(WebProperties webProperties) {
        FilterRegistrationBean<ClientAddressFilter> registration =
                new FilterRegistrationBean<>(new ClientAddressFilter(webProperties.trustedProxies()));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
