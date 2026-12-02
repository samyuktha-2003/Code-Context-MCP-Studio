package com.codecontext.parser;

import com.codecontext.scanner.ScannedFile;

import java.util.Set;

/**
 * Contract for structural source-code parsers.
 */
public interface CodeParser {
    Set<String> supportedLanguages();

    ParseResult parse(String repoId, ScannedFile file);
}
