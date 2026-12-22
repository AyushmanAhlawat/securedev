package com.securedev.backend.preview;

/** Where the running preview gateway listens (127.0.0.1) and its per-start key. INTERNAL; never logged. */
public record PreviewGatewayEndpoint(int hostPort, String key) {

    @Override
    public String toString() {
        return "PreviewGatewayEndpoint[127.0.0.1:" + hostPort + "]";
    }
}
