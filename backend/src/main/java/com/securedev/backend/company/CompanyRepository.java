package com.securedev.backend.company;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Companies themselves are not tenant data (the table every company_id points to). */
public interface CompanyRepository extends JpaRepository<Company, Long> {

    Optional<Company> findBySlug(String slug);

    boolean existsBySlug(String slug);
}
