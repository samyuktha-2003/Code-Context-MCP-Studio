package com.codecontext.model;

/**
 * Directed relationship edge between a source code chunk/symbol and a target symbol or file.
 */
public record CodeRelation(
        String id,
        String repoId,
        String sourceChunkId,
        String sourceSymbol,
        String sourceFilePath,
        RelationType relationType,
        String targetSymbol,
        int lineNumber
) {
}
