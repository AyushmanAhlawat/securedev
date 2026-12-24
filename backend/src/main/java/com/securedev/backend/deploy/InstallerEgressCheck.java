package com.securedev.backend.deploy;

import com.securedev.backend.packages.InstallerEgress;
import org.springframework.stereotype.Component;

import java.util.List;

/** J1.8: in production the toolchain installer reaches only its allow-listed hosts (a WARN when it is open). */
@Component
public class InstallerEgressCheck implements StartupCheck {

    static final String NAME = "installer-egress";

    private final InstallerEgress installerEgress;

    public InstallerEgressCheck(InstallerEgress installerEgress) {
        this.installerEgress = installerEgress;
    }

    @Override
    public int order() {
        return 25;
    }

    @Override
    public List<Result> run() {
        return List.of(installerEgress.restricted()
                ? Result.pass(NAME, "the installer reaches only its allow-listed hosts")
                : Result.warn(NAME, "the installer can reach the whole internet (securedev.installer-egress.restricted=false)"));
    }
}
