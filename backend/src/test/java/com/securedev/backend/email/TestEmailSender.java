package com.securedev.backend.email;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Feature O2 tests: emails are kept in memory (never sent); tests read codes and links from them. */
@Component
@Primary
public class TestEmailSender implements EmailSender {

    public record SentEmail(String to, String subject, String body) {
    }

    private final List<SentEmail> sentEmails = new CopyOnWriteArrayList<>();

    @Override
    public void send(String toAddress, String subject, String body) {
        sentEmails.add(new SentEmail(toAddress, subject, body));
    }

    public List<SentEmail> sentTo(String toAddress) {
        return sentEmails.stream().filter(email -> email.to().equalsIgnoreCase(toAddress)).toList();
    }

    /** The first match of the pattern's group 1 in the newest email to that address with that subject. */
    public Optional<String> latest(String toAddress, String subject, Pattern pattern) {
        List<SentEmail> matching = sentTo(toAddress).stream().filter(email -> email.subject().equals(subject)).toList();
        if (matching.isEmpty()) {
            return Optional.empty();
        }
        Matcher matcher = pattern.matcher(matching.getLast().body());
        return matcher.find() ? Optional.of(matcher.group(1)) : Optional.empty();
    }
}
