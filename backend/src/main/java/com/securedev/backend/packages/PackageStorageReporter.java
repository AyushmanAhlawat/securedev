package com.securedev.backend.packages;

/** Daily size report of the package caches (log only; the cleanup policy comes with Feature J). */
public interface PackageStorageReporter {

    /** Sizes and file counts of the npm cache and the crates cache; links are never followed. */
    PackageStorageReport reportPackageStorage();

    record PackageStorageReport(long npmBytes, long npmFiles, long cratesBytes, long cratesFiles) {
    }
}
