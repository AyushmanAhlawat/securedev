package com.securedev.backend.sharedstate;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.session.data.redis.config.annotation.web.http.EnableRedisHttpSession;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

import java.time.Duration;

/**
 * Sessions in Redis (they survive a restart or deploy; the session row in MySQL stays the source of truth for
 * revocation). Idle timeout = server.servlet.session.timeout; keys under sd:&lt;instance&gt;:session.
 */
@Configuration
@ConditionalOnProperty(name = "securedev.state.store", havingValue = "redis", matchIfMissing = true)
@EnableRedisHttpSession(redisNamespace = "${securedev.state.session-namespace:sd:${securedev.instance.id:local}:session}")
public class RedisSessionConfig {

    /** The cookie exactly as before (server.servlet.session.cookie.*), now written by Spring Session. */
    @Bean
    CookieSerializer cookieSerializer(Environment environment) {
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName(environment.getProperty("server.servlet.session.cookie.name", "SDSESSION"));
        serializer.setUseHttpOnlyCookie(environment.getProperty("server.servlet.session.cookie.http-only", Boolean.class, true));
        serializer.setSameSite(capitalized(environment.getProperty("server.servlet.session.cookie.same-site", "lax")));
        serializer.setUseSecureCookie(environment.getProperty("server.servlet.session.cookie.secure", Boolean.class, false));
        serializer.setCookiePath("/");
        serializer.setUseBase64Encoding(false);
        return serializer;
    }

    @Bean
    org.springframework.session.config.SessionRepositoryCustomizer<org.springframework.session.data.redis.RedisSessionRepository>
            sessionTimeout(Environment environment) {
        Duration idle = environment.getProperty("server.servlet.session.timeout", Duration.class, Duration.ofHours(8));
        return repository -> repository.setDefaultMaxInactiveInterval(idle);
    }

    private static String capitalized(String sameSite) {
        return sameSite.isEmpty() ? sameSite : sameSite.substring(0, 1).toUpperCase() + sameSite.substring(1).toLowerCase();
    }
}
