package com.securedev.backend.web;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * J2: the app behind its TLS reverse proxy ({@code securedev.web.*}).
 *
 * @param allowedOrigins the frontend origin(s) for CORS (production: the app's https origin only)
 * @param trustedProxies exact addresses of the reverse proxy; only a request coming from one of them may name the
 *                       client (X-Forwarded-For) and the scheme (X-Forwarded-Proto). Empty = nobody (development).
 * @param secureCookies  SDSESSION and XSRF-TOKEN get {@code Secure} (production: required)
 */
@ConfigurationProperties(prefix = "securedev.web")
public record WebProperties(
        List<String> allowedOrigins,
        @DefaultValue List<String> trustedProxies,
        @DefaultValue("false") boolean secureCookies
) {

    public WebProperties {
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
        trustedProxies = trustedProxies == null ? List.of() : trustedProxies.stream().map(String::trim)
                .filter(address -> !address.isEmpty()).toList();
        for (String proxy : trustedProxies) {
            if (ClientAddressFilter.ipLiteral(proxy).isEmpty()) {
                throw new IllegalArgumentException("securedev.web.trusted-proxies: only IP addresses");
            }
        }
    }
}
