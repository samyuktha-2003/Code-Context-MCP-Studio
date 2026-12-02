package com.codecontext.scanner;

import java.nio.file.Path;

/**
 * Represents a discovered source file ready for incremental check and parsing.
 */
public record ScannedFile(
        Path absolutePath,
        String relativePath,
        String language,
        String content,
        String sha256Hash,
        long lastModifiedEpochMs,
        long sizeBytes
) {
}
