package com.securedev.backend.auth;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Feature O2: what a company's details may be. The slug (typed at sign-in) is 3–40 of a–z, 0–9 and single dashes,
 * not on the reserved list; the choices match the frontend's data/company-options.ts.
 */
@Component
public class CompanyDetailsRules {

    static final Pattern SLUG = Pattern.compile("^[a-z0-9]+(?:-[a-z0-9]+)*$");
    static final int SLUG_MIN = 3;
    static final int SLUG_MAX = 40;
    static final int NAME_MAX = 120;
    static final Set<String> BUSINESS_TYPES = Set.of("SOFTWARE_AGENCY", "PRODUCT_COMPANY", "IT_SERVICES",
            "FREELANCE", "EDUCATION", "OTHER");
    static final Set<String> TEAM_SIZES = Set.of("1-5", "6-20", "21-50", "51-200", "201+");
    private static final Pattern COUNTRY = Pattern.compile("^[A-Z]{2}$");

    private final Set<String> reservedSlugs;

    public CompanyDetailsRules() {
        try {
            this.reservedSlugs = new ClassPathResource("auth/reserved-slugs.txt").getContentAsString(StandardCharsets.UTF_8)
                    .lines().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException missingList) {
            throw new UncheckedIOException(missingList);
        }
    }

    /** @return why the slug cannot be used (empty = its form is fine; uniqueness is checked separately) */
    Optional<String> slugProblem(String slug) {
        if (slug == null || slug.length() < SLUG_MIN || slug.length() > SLUG_MAX || !SLUG.matcher(slug).matches()) {
            return Optional.of("Use 3 to 40 characters: a–z, 0–9 and single dashes");
        }
        if (reservedSlugs.contains(slug)) {
            return Optional.of("This short name is reserved");
        }
        return Optional.empty();
    }

    /** "Acme Labs, Inc." → "acme-labs-inc" (same rule as the frontend). */
    static String suggestSlug(String companyName) {
        String slug = Normalizer.normalize(companyName == null ? "" : companyName, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return slug.length() <= SLUG_MAX ? slug : slug.substring(0, SLUG_MAX).replaceAll("-+$", "");
    }

    public void requireValidDetails(String name, String businessType, String country, String timeZone, String teamSize) {
        if (name == null || name.isBlank() || name.strip().length() > NAME_MAX) {
            throw badRequest("The company name must be 1 to 120 characters");
        }
        if (!BUSINESS_TYPES.contains(businessType)) {
            throw badRequest("Choose a type of business");
        }
        if (country == null || !COUNTRY.matcher(country).matches()) {
            throw badRequest("Choose a country");
        }
        if (!TEAM_SIZES.contains(teamSize)) {
            throw badRequest("Choose a team size");
        }
        try {
            if (timeZone == null || timeZone.length() > 64 || ZoneId.of(timeZone) == null) {
                throw badRequest("Choose a time zone");
            }
        } catch (DateTimeException unknownZone) {
            throw badRequest("Choose a time zone");
        }
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
