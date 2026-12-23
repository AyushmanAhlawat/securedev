package com.securedev.backend.auth;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Feature O2: 12–128 characters and not on the bundled list of common passwords. The password is never logged. */
@Component
public class PasswordPolicy {

    static final int MIN_LENGTH = 12;
    static final int MAX_LENGTH = 128;
    static final String LENGTH_MESSAGE = "The password must be 12 to 128 characters";
    static final String COMMON_MESSAGE = "This password is too common. Choose another one";

    private final Set<String> commonPasswords;

    public PasswordPolicy() {
        try {
            String list = new ClassPathResource("auth/common-passwords.txt").getContentAsString(StandardCharsets.UTF_8);
            this.commonPasswords = list.lines().map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#")).collect(Collectors.toUnmodifiableSet());
        } catch (IOException missingList) {
            throw new UncheckedIOException(missingList);
        }
    }

    public void requireAcceptable(String password) {
        if (password == null || password.length() < MIN_LENGTH || password.length() > MAX_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, LENGTH_MESSAGE);
        }
        if (commonPasswords.contains(password.toLowerCase(Locale.ROOT))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, COMMON_MESSAGE);
        }
    }
}
