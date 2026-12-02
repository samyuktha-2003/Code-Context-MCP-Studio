package com.codecontext.parser;

import com.codecontext.model.CodeChunk;
import com.codecontext.model.CodeRelation;

import java.util.List;

/**
 * Output of parsing a single source file into structural chunks and dependency relations.
 */
public record ParseResult(
        List<CodeChunk> chunks,
        List<CodeRelation> relations,
        boolean parsedWithFallback,
        String warningMessage
) {
}
