package com.securedev.backend.deploy;

/**
 * J1/J2: one production start-up check. It runs only with SECUREDEV_ENV=production, before the web server opens its
 * port; a FAIL stops the start, a WARN is logged. Messages are fixed texts with numbers — never secrets or tokens.
 */
public interface StartupCheck {

    enum Status { PASS, WARN, FAIL }

    record Result(String check, Status status, String message) {

        static Result pass(String check, String message) {
            return new Result(check, Status.PASS, message);
        }

        static Result warn(String check, String message) {
            return new Result(check, Status.WARN, message);
        }

        static Result fail(String check, String message) {
            return new Result(check, Status.FAIL, message);
        }
    }

    /** Lower runs first (cheap configuration checks before Docker probes). */
    int order();

    java.util.List<Result> run();
}
