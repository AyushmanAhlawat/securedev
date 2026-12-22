package com.securedev.backend.company;

import java.util.function.Supplier;

/**
 * Feature O1: the company the current work belongs to. In a web request it is the signed-in session's company (never
 * a request parameter); background work runs explicitly in the company of the row it handles.
 */
public interface CompanyContext {

    /**
     * @return the current company
     * @throws org.springframework.web.server.ResponseStatusException 401 in a request without a signed-in company
     * @throws IllegalStateException outside a request when no company was set (a bug: fail closed)
     */
    Long requireCompanyId();

    /** Runs the work in the given company (background jobs, webhooks, terminal and preview threads). */
    <T> T callAs(Long companyId, Supplier<T> work);

    default void runAs(Long companyId, Runnable work) {
        callAs(companyId, () -> {
            work.run();
            return null;
        });
    }

    /** Wraps a task so it runs in the company that is current now (for async executors). */
    Runnable inCurrentCompany(Runnable task);
}
