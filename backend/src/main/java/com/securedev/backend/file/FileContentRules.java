package com.securedev.backend.file;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;

/**
 * What a save and a create accept as file content (Feature C2: one copy for both). Text only, written exactly as
 * sent (line endings are never changed).
 */
final class FileContentRules {

    /** Large enough for generated files such as lock files; anything bigger belongs in the terminal. */
    static final int MAX_TEXT_BYTES = 5 * 1024 * 1024;
    static final String TOO_LARGE_MESSAGE =
            "The file is larger than 5 MB, the most a save or create accepts. Edit large files in the terminal.";
    static final String TOO_LARGE_TO_OPEN_MESSAGE =
            "The file is larger than 5 MB, the most the editor opens. Open it in the terminal.";

    private FileContentRules() {
    }

    /** @return the content as UTF-8 bytes */
    static byte[] requireSavableText(String content) {
        if (content.indexOf('\0') >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Binary content cannot be saved");
        }
        byte[] contentBytes = content.getBytes(StandardCharsets.UTF_8);
        if (contentBytes.length > MAX_TEXT_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, TOO_LARGE_MESSAGE);
        }
        return contentBytes;
    }
}
