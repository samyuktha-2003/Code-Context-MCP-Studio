package com.codecontext.model;

import java.util.List;
import java.util.Map;

/**
 * Represents a structurally parsed unit of source code along with metadata and its embedding vector.
 */
public record CodeChunk(
        String id,
        String repoId,
        String filePath,
        String language,
        ChunkType chunkType,
        String symbolName,
        String qualifiedName,
        String parentSymbol,
        int startLine,
        int endLine,
        String signature,
        String docstring,
        List<String> annotations,
        List<String> modifiers,
        List<String> imports,
        String sourceCode,
        String contentHash,
        Map<String, String> metadata,
        float[] embedding
) {
    public String embeddingText() {
        StringBuilder sb = new StringBuilder();
        sb.append(language).append(' ').append(chunkType.name().toLowerCase()).append(' ');
        if (qualifiedName != null && !qualifiedName.isBlank()) {
            sb.append(qualifiedName).append(' ');
        }
        if (signature != null && !signature.isBlank()) {
            sb.append(signature).append('\n');
        }
        if (docstring != null && !docstring.isBlank()) {
            sb.append(docstring).append('\n');
        }
        if (annotations != null && !annotations.isEmpty()) {
            sb.append(String.join(" ", annotations)).append('\n');
        }
        if (sourceCode != null) {
            sb.append(sourceCode);
        }
        return sb.toString();
    }

    public CodeChunk withEmbedding(float[] newEmbedding) {
        return new CodeChunk(
                id, repoId, filePath, language, chunkType, symbolName, qualifiedName, parentSymbol,
                startLine, endLine, signature, docstring, annotations, modifiers, imports,
                sourceCode, contentHash, metadata, newEmbedding
        );
    }
}
