package com.securedev.backend.deploy;

import java.util.Optional;

/**
 * J1: rootless Docker's user namespace for one host user: container uid 0 = the host user itself; container uid N
 * (N ≥ 1) = {@code subordinateStart + N - 1} (the user's line in /etc/subuid: "name:start:count").
 */
public record RootlessUidMapping(long hostUid, long subordinateStart, long subordinateCount) {

    /** The host uid that container uid {@code containerUid} owns files as. */
    public long hostUidOf(long containerUid) {
        if (containerUid == 0) {
            return hostUid;
        }
        if (containerUid < 0 || containerUid > subordinateCount) {
            throw new IllegalArgumentException("container uid " + containerUid + " is outside the mapped range");
        }
        return subordinateStart + containerUid - 1;
    }

    /** The user's entry in an /etc/subuid text (by name or by numeric uid). */
    public static Optional<RootlessUidMapping> parse(String subuidText, String userName, long hostUid) {
        for (String line : subuidText.split("\\R")) {
            String[] fields = line.strip().split(":");
            if (fields.length != 3 || !(fields[0].equals(userName) || fields[0].equals(String.valueOf(hostUid)))) {
                continue;
            }
            try {
                return Optional.of(new RootlessUidMapping(hostUid, Long.parseLong(fields[1]), Long.parseLong(fields[2])));
            } catch (NumberFormatException malformed) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }
}
