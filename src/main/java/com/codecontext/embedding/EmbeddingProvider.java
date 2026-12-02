package com.codecontext.embedding;

import java.util.ArrayList;
import java.util.List;

/**
 * Generates dense vector embeddings for source code chunks and natural-language queries.
 */
public interface EmbeddingProvider {

    String name();

    int dimension();

    float[] embed(String text) throws EmbeddingException;

    default List<float[]> embedBatch(List<String> texts) throws EmbeddingException {
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (String text : texts) {
            vectors.add(embed(text));
        }
        return vectors;
    }
}
