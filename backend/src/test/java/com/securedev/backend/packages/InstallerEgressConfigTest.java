package com.securedev.backend.packages;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** J1.8: the installer's SNI allow-list: only these names, only from the installer network, TLS untouched. */
class InstallerEgressConfigTest {

    @Test
    void onlyAllowedNamesFromTheInstallerSubnet() {
        String config = InstallerEgressImpl.streamConfig(List.of("10.210.9.0/24"), List.of("nodejs.org", "github.com"));
        assertTrue(config.contains("    default 127.0.0.1:9;\n"), "anything else goes nowhere");
        assertTrue(config.contains("    nodejs.org nodejs.org:443;\n") && config.contains("    github.com github.com:443;\n"));
        assertTrue(config.contains("    allow 10.210.9.0/24;\n    deny all;\n"), "never from workspace networks");
        assertTrue(config.contains("ssl_preread on;"));
        assertEquals(-1, config.indexOf("ssl_certificate"), "nothing is decrypted");
    }

    @Test
    void hostNamesAreChecked() {
        for (String bad : List.of("*.github.com", "github.com;", "github.com evil.com", "localhost", "GITHUB.COM", "")) {
            assertThrows(IllegalArgumentException.class, () -> new InstallerEgressProperties(true, List.of(bad)), bad);
        }
    }
}
