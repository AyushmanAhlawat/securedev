package com.securedev.backend.toolchain.dto;

/** A version found in the repo's mise.toml / .tool-versions; not used until the owner confirms it. */
public record ProposedToolchainResponse(String tool, String requestedVersion) {
}
