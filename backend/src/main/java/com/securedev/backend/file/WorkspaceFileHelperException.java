package com.securedev.backend.file;

import com.securedev.backend.terminal.WorkspaceWorkTreeGuard;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Feature C2: what the file helper answered when it did not succeed. Never carries container output. */
public class WorkspaceFileHelperException extends RuntimeException {

    public enum Outcome {
        NOT_FOUND, EXISTS, VERSION_MISMATCH, NOT_A_FILE, LINK_IN_PATH, TOO_LARGE, PARENT_NOT_FOLDER, NOT_A_FOLDER,
        OUTSIDE_WORKSPACE, REQUIRED_PARENT_MISSING, FAILED,
        /** A folder still has entries (delete without recursive, or new ones appeared while deleting). */
        NOT_EMPTY,
        /** A recursive delete would remove more entries than allowed: nothing was removed. */
        TOO_MANY_ENTRIES,
        /** The server's kernel lacks openat2/renameat2: the helper never falls back to path-based calls. */
        UNSUPPORTED_KERNEL,
        /** The container's image has no helper (exit 126/127): never recreated silently. */
        HELPER_MISSING
    }

    static final String UNSUPPORTED_KERNEL_MESSAGE = "File operations are unavailable on this server (kernel too old)";
    static final String HELPER_MISSING_MESSAGE = "File operations are unavailable for this workspace right now";
    static final String NOT_EMPTY_MESSAGE = "This folder is not empty; delete it with everything in it";
    static final String TOO_MANY_ENTRIES_MESSAGE = "This folder holds too many files to delete here; delete it in the terminal";

    private final Outcome outcome;

    public WorkspaceFileHelperException(Outcome outcome) {
        super("File helper: " + outcome);
        this.outcome = outcome;
    }

    public Outcome outcome() {
        return outcome;
    }

    /** The fixed answer for this outcome (the same messages the file API always gave); failureMessage for a 500. */
    public ResponseStatusException toResponse(String failureMessage) {
        return switch (outcome) {
            case NOT_FOUND -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Path not found");
            case EXISTS -> new ResponseStatusException(HttpStatus.CONFLICT, WorkspacePathResolverImpl.PATH_EXISTS_MESSAGE);
            case VERSION_MISMATCH -> new ResponseStatusException(HttpStatus.CONFLICT,
                    WorkspaceFileContentServiceImpl.FILE_CHANGED_MESSAGE);
            case NOT_A_FILE -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path is not a file");
            case NOT_A_FOLDER -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path is not a folder");
            case LINK_IN_PATH -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    WorkspaceWorkTreeGuard.LINK_IN_PATH_MESSAGE);
            case OUTSIDE_WORKSPACE -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path is outside the workspace");
            case TOO_LARGE -> new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, FileContentRules.TOO_LARGE_MESSAGE);
            case PARENT_NOT_FOLDER -> new ResponseStatusException(HttpStatus.CONFLICT,
                    WorkspacePathResolverImpl.PARENT_NOT_FOLDER_MESSAGE);
            case REQUIRED_PARENT_MISSING, FAILED -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    failureMessage);
            case NOT_EMPTY -> new ResponseStatusException(HttpStatus.CONFLICT, NOT_EMPTY_MESSAGE);
            case TOO_MANY_ENTRIES -> new ResponseStatusException(HttpStatus.CONFLICT, TOO_MANY_ENTRIES_MESSAGE);
            case UNSUPPORTED_KERNEL -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    UNSUPPORTED_KERNEL_MESSAGE);
            case HELPER_MISSING -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, HELPER_MISSING_MESSAGE);
        };
    }
}
