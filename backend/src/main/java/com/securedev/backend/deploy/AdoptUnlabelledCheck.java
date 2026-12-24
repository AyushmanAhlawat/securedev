package com.securedev.backend.deploy;

import com.securedev.backend.runtime.RuntimeInstanceProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/** J1: a production server adopts no unlabelled Docker objects (only ones made before instance labels existed). */
@Component
public class AdoptUnlabelledCheck implements StartupCheck {

    static final String NAME = "adopt-unlabelled";

    private final RuntimeInstanceProperties runtimeInstanceProperties;

    public AdoptUnlabelledCheck(RuntimeInstanceProperties runtimeInstanceProperties) {
        this.runtimeInstanceProperties = runtimeInstanceProperties;
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public List<Result> run() {
        return List.of(runtimeInstanceProperties.adoptUnlabelled()
                ? Result.fail(NAME, "securedev.instance.adopt-unlabelled must be false in production")
                : Result.pass(NAME, "off"));
    }
}
