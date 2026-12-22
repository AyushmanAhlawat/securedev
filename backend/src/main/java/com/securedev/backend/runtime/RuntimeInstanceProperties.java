package com.securedev.backend.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.regex.Pattern;

/**
 * Which SecureDev installation owns a Docker object ({@code securedev.instance.*}). Every container and network
 * SecureDev creates carries label securedev.instance=&lt;id&gt;, and SecureDev only ever inspects, stops, removes or
 * reaps objects with ITS id: another installation, or a test run, on the same Docker is never touched.
 *
 * @param id               e.g. "local"; tests use a random id
 * @param adoptUnlabelled  also treat managed objects WITHOUT an instance label as ours (objects created before
 *                         instance labels existed). Never on in tests.
 */
@ConfigurationProperties(prefix = "securedev.instance")
public record RuntimeInstanceProperties(
        @DefaultValue("local") String id,
        @DefaultValue("false") boolean adoptUnlabelled
) {

    private static final Pattern INSTANCE_ID_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");

    public RuntimeInstanceProperties {
        if (id == null || !INSTANCE_ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException("securedev.instance.id must be 1-63 lowercase letters, digits or '-'");
        }
    }
}
