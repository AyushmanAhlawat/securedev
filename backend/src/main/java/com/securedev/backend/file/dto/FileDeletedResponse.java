package com.securedev.backend.file.dto;

import com.securedev.backend.file.FileType;

/** C2 Part 3: what a delete removed (the path itself included in removedEntries). */
public record FileDeletedResponse(String path, FileType type, int removedEntries) {
}
