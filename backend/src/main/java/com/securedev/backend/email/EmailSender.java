package com.securedev.backend.email;

/** Feature O2: sends one plain-text email (codes, links, notices). Callers never log the body. */
public interface EmailSender {

    void send(String toAddress, String subject, String body);
}
