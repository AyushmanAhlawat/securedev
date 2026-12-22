package com.securedev.backend.file;


/**
 * Type of an entry inside a workspace directory.
 * Serialized to JSON as "FILE" or "DIRECTORY".
 */

public enum FileType {
    FILE,
    DIRECTORY
}
