package com.securedev.backend.deploy;

import org.springframework.stereotype.Component;

import java.util.List;

/** J1: the backend never runs as root (systemd unit: its own user; see docs/deploy-checklist.md). */
@Component
public class ProcessUserCheck implements StartupCheck {

    static final String NAME = "process-user";

    @Override
    public int order() {
        return 10;
    }

    @Override
    public List<Result> run() {
        long uid = new com.sun.security.auth.module.UnixSystem().getUid();
        return List.of(uid == 0
                ? Result.fail(NAME, "SecureDev runs as root; run it as its own user (deploy/systemd/securedev-backend.service)")
                : Result.pass(NAME, "runs as uid " + uid));
    }
}
