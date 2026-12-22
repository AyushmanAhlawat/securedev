package com.securedev.backend.company;

import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;

/**
 * Feature O1: base of every repository for tenant data. It has no id-only finders (no findById/findAll): every read
 * a repository declares takes the company ({@code companyId}), or is marked {@link AllCompanies} for a system job.
 * {@code TenantRepositoryRulesTest} enforces both.
 */
@NoRepositoryBean
public interface TenantRepository<T, ID> extends Repository<T, ID> {

    <S extends T> S save(S entity);

    <S extends T> Iterable<S> saveAll(Iterable<S> entities);

    <S extends T> S saveAndFlush(S entity);

    /** Deletes an entity that was loaded with its company. */
    void delete(T entity);

    void flush();
}
