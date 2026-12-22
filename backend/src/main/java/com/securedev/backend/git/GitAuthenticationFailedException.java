package com.securedev.backend.git;

/** GitHub refused the App token git was given. The message is fixed and safe to log or return. */
public class GitAuthenticationFailedException extends IllegalStateException {

    public static final String SAFE_MESSAGE = "GitHub rejected the SecureDev App token";

    public GitAuthenticationFailedException() {
        super(SAFE_MESSAGE);
    }
}
