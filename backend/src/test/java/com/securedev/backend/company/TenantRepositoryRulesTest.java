package com.securedev.backend.company;

import jakarta.persistence.Entity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.ResolvableType;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature O1: tenant data is only ever read with its company. Fails when a tenant entity lacks company_id, when a
 * tenant repository has id-only finders (extends a CRUD repository), or when one of its methods neither takes the
 * company ({@code companyId}) nor is marked {@link AllCompanies} with a reason.
 */
class TenantRepositoryRulesTest {

    private static final String BASE_PACKAGE = "com.securedev.backend";
    /**
     * Not tenant data: the tenants themselves, the toolchain store shared by every company, and a sign-up before its
     * company exists (found only through the signer's own session).
     */
    private static final Set<String> NON_TENANT_ENTITIES = Set.of("Company", "ToolchainInstall", "AccountSignup");
    private static final Set<String> TENANT_REPOSITORY_BASE_METHODS = Arrays.stream(TenantRepository.class.getMethods())
            .map(Method::getName).collect(java.util.stream.Collectors.toSet());

    @Test
    void everyTenantEntityHasACompany() throws Exception {
        List<String> missing = new ArrayList<>();
        for (Class<?> entityType : scan(new AnnotationTypeFilter(Entity.class), false)) {
            boolean tenant = !NON_TENANT_ENTITIES.contains(entityType.getSimpleName());
            if (tenant && ReflectionUtils.findField(entityType, "companyId") == null) {
                missing.add(entityType.getSimpleName());
            }
        }
        assertEquals(List.of(), missing, "tenant entities without companyId");
    }

    @Test
    void everyTenantRepositoryQueryTakesTheCompany() throws Exception {
        List<String> violations = new ArrayList<>();
        int checkedRepositories = 0;
        for (Class<?> repositoryType : scan(new AssignableTypeFilter(Repository.class), true)) {
            Class<?> domainType = ResolvableType.forClass(repositoryType).as(Repository.class).getGeneric(0).resolve();
            if (domainType == null || NON_TENANT_ENTITIES.contains(domainType.getSimpleName())
                    || ReflectionUtils.findField(domainType, "companyId") == null) {
                continue;
            }
            checkedRepositories++;
            if (CrudRepository.class.isAssignableFrom(repositoryType)
                    || org.springframework.data.repository.ListCrudRepository.class.isAssignableFrom(repositoryType)) {
                violations.add(repositoryType.getSimpleName() + " has id-only finders: extend TenantRepository");
            }
            for (Method method : repositoryType.getDeclaredMethods()) {
                if (method.isSynthetic() || method.isDefault()
                        || TENANT_REPOSITORY_BASE_METHODS.contains(method.getName())) {
                    continue;
                }
                AllCompanies allCompanies = method.getAnnotation(AllCompanies.class);
                boolean takesCompany = Arrays.stream(method.getParameters()).map(Parameter::getName)
                        .anyMatch("companyId"::equals);
                if (!takesCompany && (allCompanies == null || allCompanies.value().isBlank())) {
                    violations.add(repositoryType.getSimpleName() + "." + method.getName()
                            + " neither takes companyId nor is marked @AllCompanies");
                }
            }
        }
        assertTrue(checkedRepositories >= 19, "found the tenant repositories (" + checkedRepositories + ")");
        assertEquals(List.of(), violations);
    }

    /** The rule itself: a method without the company is caught (guards against the scan silently passing). */
    @Test
    void theRuleCatchesAMethodWithoutTheCompany() throws Exception {
        Method withoutCompany = ExampleRepository.class.getDeclaredMethod("findByName", String.class);
        assertTrue(Arrays.stream(withoutCompany.getParameters()).noneMatch(p -> p.getName().equals("companyId")));
        Method withCompany = ExampleRepository.class.getDeclaredMethod("findByCompanyIdAndName", Long.class,
                String.class);
        assertTrue(Arrays.stream(withCompany.getParameters()).anyMatch(p -> p.getName().equals("companyId")),
                "parameter names are compiled in (-parameters)");
    }

    interface ExampleRepository {
        Object findByName(String name);

        Object findByCompanyIdAndName(Long companyId, String name);
    }

    private static List<Class<?>> scan(org.springframework.core.type.filter.TypeFilter filter, boolean interfaces)
            throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition beanDefinition) {
                return interfaces ? beanDefinition.getMetadata().isInterface()
                        : beanDefinition.getMetadata().isConcrete();
            }
        };
        scanner.addIncludeFilter(filter);
        List<Class<?>> types = new ArrayList<>();
        for (var candidate : scanner.findCandidateComponents(BASE_PACKAGE)) {
            types.add(Class.forName(candidate.getBeanClassName()));
        }
        return types;
    }
}
