package com.securedev.backend.company;

import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.util.function.Supplier;

/** A company set for this thread wins; otherwise, inside a web request, the session's company. */
@Component
public class ThreadCompanyContext implements CompanyContext {

    private static final ThreadLocal<Long> CURRENT_COMPANY_ID = new ThreadLocal<>();

    private final CurrentUserProvider currentUserProvider;

    public ThreadCompanyContext(CurrentUserProvider currentUserProvider) {
        this.currentUserProvider = currentUserProvider;
    }

    @Override
    public Long requireCompanyId() {
        Long companyId = CURRENT_COMPANY_ID.get();
        if (companyId != null) {
            return companyId;
        }
        if (RequestContextHolder.getRequestAttributes() == null) {
            throw new IllegalStateException("No company set for this background work");
        }
        return currentUserProvider.getCurrentCompanyId();
    }

    @Override
    public <T> T callAs(Long companyId, Supplier<T> work) {
        if (companyId == null) {
            throw new IllegalArgumentException("companyId is required");
        }
        Long previousCompanyId = CURRENT_COMPANY_ID.get();
        CURRENT_COMPANY_ID.set(companyId);
        try {
            return work.get();
        } finally {
            if (previousCompanyId == null) {
                CURRENT_COMPANY_ID.remove();
            } else {
                CURRENT_COMPANY_ID.set(previousCompanyId);
            }
        }
    }

    @Override
    public Runnable inCurrentCompany(Runnable task) {
        Long companyId = currentCompanyIdOrNull();
        return companyId == null ? task : () -> runAs(companyId, task);
    }

    private Long currentCompanyIdOrNull() {
        Long companyId = CURRENT_COMPANY_ID.get();
        if (companyId != null || RequestContextHolder.getRequestAttributes() == null) {
            return companyId;
        }
        try {
            return currentUserProvider.getCurrentCompanyId();
        } catch (ResponseStatusException notSignedIn) {
            return null; // e.g. a webhook request: the task sets its own company
        }
    }
}
