package com.securedev.backend.preview;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads {@code /proc/net/tcp} and {@code /proc/net/tcp6} text: listening ports only (state 0A) and whether each is
 * reachable from outside the container or bound to loopback only. Nothing else (no process, no peer) is read.
 */
final class ListeningSockets {

    private static final String LISTEN_STATE = "0A";
    /** 127.0.0.11 in /proc/net/tcp byte order. */
    private static final String DOCKER_EMBEDDED_DNS = "0B00007F";
    private static final String IPV6_LOOPBACK = "00000000000000000000000001000000";
    private static final String IPV4_MAPPED_PREFIX = "0000000000000000FFFF0000";

    private ListeningSockets() {
    }

    /** @return port → true if it listens on loopback ONLY (no 0.0.0.0, :: or container address) */
    static Map<Integer, Boolean> parse(String procNetTcpText) {
        Map<Integer, Boolean> loopbackOnlyByPort = new TreeMap<>();
        if (procNetTcpText == null) {
            return loopbackOnlyByPort;
        }
        for (String line : procNetTcpText.split("\n")) {
            String[] fields = line.trim().split("\\s+");
            // "sl local_address rem_address st ...": the header line has no ':' in its first field.
            if (fields.length < 4 || !fields[0].endsWith(":") || !LISTEN_STATE.equalsIgnoreCase(fields[3])) {
                continue;
            }
            int separator = fields[1].lastIndexOf(':');
            if (separator <= 0) {
                continue;
            }
            String address = fields[1].substring(0, separator).toUpperCase(Locale.ROOT);
            if (address.equals(DOCKER_EMBEDDED_DNS)) {
                continue; // dockerd's resolver in every container on a user-defined network, not the member's
            }
            int port;
            try {
                port = Integer.parseInt(fields[1].substring(separator + 1), 16);
            } catch (NumberFormatException notAPort) {
                continue;
            }
            boolean loopback = isLoopback(address);
            loopbackOnlyByPort.merge(port, loopback, (already, next) -> already && next);
        }
        return loopbackOnlyByPort;
    }

    /** Addresses are hex in host (little-endian) byte order per 32-bit word: 127.0.0.1 is "0100007F". */
    private static boolean isLoopback(String hexAddress) {
        if (hexAddress.length() == 8) {
            return hexAddress.endsWith("7F");
        }
        if (hexAddress.length() == 32) {
            return hexAddress.equals(IPV6_LOOPBACK)
                    || (hexAddress.startsWith(IPV4_MAPPED_PREFIX) && hexAddress.endsWith("7F"));
        }
        return false;
    }
}
