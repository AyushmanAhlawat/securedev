package com.securedev.backend.packages;

/** Where a package came from through the gateway. */
public enum PackageEcosystem {
    /** npm, pnpm and yarn (all through Verdaccio). */
    NPM,
    /** cargo (through the gateway's crates.io cache). */
    CRATES,
    /** T-G1: Maven (and the Maven wrapper) through the gateway's Maven Central cache; name = groupId:artifactId. */
    MAVEN
}
