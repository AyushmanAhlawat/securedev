package com.securedev.backend.company;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Feature O1: a tenant repository method that deliberately spans companies (start-up recovery, the idle reaper,
 * retention clean-up, webhook routing). Never called with request input; the caller then works per row, in that row's
 * company ({@link CompanyContext#callAs}).
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface AllCompanies {

    /** Which system job needs it. */
    String value();
}
