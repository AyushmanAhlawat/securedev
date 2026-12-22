package com.securedev.backend.preview;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Feature I4: listening ports from /proc/net/tcp + tcp6, and whether each one is loopback only. */
class ListeningSocketsTest {

    private static final String PROC_NET_TCP = """
              sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
               0: 0100007F:6989 00000000:0000 0A 00000000:00000000 00:00000000 00000000   999        0 1001 1
               1: 0100007F:18EB 00000000:0000 0A 00000000:00000000 00:00000000 00000000   999        0 1002 1
               2: 00000000:1388 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 1003 1
               3: 0100007F:1435 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 1004 1
               4: 0100007F:1388 0100007F:C350 01 00000000:00000000 00:00000000 00000000  1000        0 1005 1
               5: 0300120A:0BB8 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 1006 1
            """;
    private static final String PROC_NET_TCP6 = """
              sl  local_address                         remote_address                        st tx_queue rx_queue
               0: 00000000000000000000000001000000:0D05 00000000000000000000000000000000:0000 0A 00000000:00000000
               1: 00000000000000000000000000000000:1F90 00000000000000000000000000000000:0000 0A 00000000:00000000
               2: 0000000000000000FFFF00000100007F:2382 00000000000000000000000000000000:0000 0A 00000000:00000000
               3: 00000000000000000000000001000000:1435 00000000000000000000000000000000:0000 0A 00000000:00000000
            """;

    @Test
    void listeningPortsAndLoopbackOnly() {
        Map<Integer, Boolean> loopbackOnlyByPort = ListeningSockets.parse(PROC_NET_TCP + PROC_NET_TCP6);

        assertEquals(Map.of(
                27017, true,   // mongo on 127.0.0.1
                6379, true,    // redis on 127.0.0.1
                5000, false,   // express on 0.0.0.0
                5173, true,    // vite on 127.0.0.1 and ::1 only
                3000, false,   // on the container's own address (10.18.0.3)
                3333, true,    // ::1 only
                8080, false,   // on ::
                9090, true     // ::ffff:127.0.0.1
        ), loopbackOnlyByPort);
    }

    @Test
    void anAllInterfacesListenerWinsOverALoopbackOneOnTheSamePort() {
        Map<Integer, Boolean> loopbackOnlyByPort = ListeningSockets.parse("""
                   0: 0100007F:1435 00000000:0000 0A 0
                   1: 00000000000000000000000000000000:1435 00000000000000000000000000000000:0000 0A 0
                """);
        assertEquals(Map.of(5173, false), loopbackOnlyByPort);
    }

    /** Docker's embedded DNS listens on 127.0.0.11 (a random TCP port) in every container: never the member's. */
    @Test
    void dockersEmbeddedDnsIsNotAWorkspacePort() {
        assertEquals(Map.of(5173, false), ListeningSockets.parse("""
                   0: 0B00007F:85FD 00000000:0000 0A 0
                   1: 00000000:1435 00000000:0000 0A 0
                """));
    }

    @Test
    void nothingOrGarbageIsNoPorts() {
        assertTrue(ListeningSockets.parse(null).isEmpty());
        assertTrue(ListeningSockets.parse("").isEmpty());
        assertTrue(ListeningSockets.parse("cat: /proc/net/tcp6: No such file or directory\n 0: zz:yy 0A").isEmpty());
    }
}
