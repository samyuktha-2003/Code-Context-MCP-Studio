package com.codecontext.parser;

import com.codecontext.scanner.ScannedFile;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Dispatches scanned files to the appropriate structural parser based on detected language.
 */
public class ParserRegistry {

    private final Map<String, CodeParser> parsersByLanguage = new HashMap<>();

    public ParserRegistry() {
        List<CodeParser> parsers = List.of(
                new JavaAstCodeParser(),
                new PythonCodeParser(),
                new JsTsCodeParser(),
                new GoCodeParser(),
                new DocumentBlockParser()
        );
        for (CodeParser parser : parsers) {
            for (String lang : parser.supportedLanguages()) {
                parsersByLanguage.put(lang, parser);
            }
        }
    }

    public ParseResult parse(String repoId, ScannedFile file) {
        CodeParser parser = parsersByLanguage.get(file.language());
        if (parser == null) {
            return ChunkSupport.fallbackWindowChunks(
                    repoId, file.relativePath(), file.language(), file.content(),
                    "No specialized parser for language '" + file.language() + "'; used window chunks"
            );
        }
        try {
            return parser.parse(repoId, file);
        } catch (Exception e) {
            return ChunkSupport.fallbackWindowChunks(
                    repoId, file.relativePath(), file.language(), file.content(),
                    "Parser failure (" + e.getMessage() + "); recovered with window chunks"
            );
        }
    }
}
