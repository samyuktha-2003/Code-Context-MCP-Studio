package com.codecontext.storage;

import com.codecontext.embedding.LocalSemanticEmbeddingProvider;
import com.codecontext.model.CodeChunk;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Apache Lucene BM25 keyword search index for source-code chunks with code-aware identifier splitting.
 */
public class LuceneKeywordIndex implements AutoCloseable {

    public record KeywordHit(String chunkId, double bm25Score) {
    }

    private final Directory directory;
    private final Analyzer analyzer;
    private final IndexWriter writer;

    public LuceneKeywordIndex(Path indexDir) {
        try {
            Files.createDirectories(indexDir);
            this.directory = FSDirectory.open(indexDir);
            this.analyzer = new WhitespaceAnalyzer();
            IndexWriterConfig config = new IndexWriterConfig(analyzer)
                    .setOpenMode(IndexWriterConfig.OpenMode.CREATE_OR_APPEND);
            this.writer = new IndexWriter(directory, config);
            this.writer.commit();
        } catch (IOException e) {
            throw new StorageException("Failed to open Lucene index at " + indexDir + ": " + e.getMessage(), e);
        }
    }

    /**
     * In-memory Lucene index for isolated tests.
     */
    public LuceneKeywordIndex() {
        try {
            this.directory = new ByteBuffersDirectory();
            this.analyzer = new WhitespaceAnalyzer();
            IndexWriterConfig config = new IndexWriterConfig(analyzer);
            this.writer = new IndexWriter(directory, config);
            this.writer.commit();
        } catch (IOException e) {
            throw new StorageException("Failed to create in-memory Lucene index: " + e.getMessage(), e);
        }
    }

    public synchronized void indexChunksForFile(String repoId, String filePath, List<CodeChunk> chunks) {
        try {
            deleteChunksForFileInternal(repoId, filePath);
            for (CodeChunk chunk : chunks) {
                Document doc = new Document();
                doc.add(new StringField("chunk_id", chunk.id(), Field.Store.YES));
                doc.add(new StringField("repo_id", chunk.repoId(), Field.Store.YES));
                doc.add(new StringField("file_key", repoId + "::" + chunk.filePath(), Field.Store.NO));
                doc.add(new StringField("file_path", chunk.filePath(), Field.Store.YES));
                doc.add(new StringField("language", chunk.language().toLowerCase(Locale.ROOT), Field.Store.YES));
                doc.add(new StringField("chunk_type", chunk.chunkType().name(), Field.Store.YES));

                doc.add(new TextField("symbol_tokens", toCodeTokens(chunk.symbolName() + " " + chunk.qualifiedName()), Field.Store.NO));
                doc.add(new TextField("signature_tokens", toCodeTokens(nullSafe(chunk.signature()) + " " + nullSafe(chunk.docstring())), Field.Store.NO));
                doc.add(new TextField("path_tokens", toCodeTokens(chunk.filePath()), Field.Store.NO));
                doc.add(new TextField("body_tokens", toCodeTokens(chunk.sourceCode()), Field.Store.NO));

                writer.addDocument(doc);
            }
            writer.commit();
        } catch (IOException e) {
            throw new StorageException("Failed to update Lucene index for " + filePath + ": " + e.getMessage(), e);
        }
    }

    public synchronized void deleteChunksForFile(String repoId, String filePath) {
        try {
            deleteChunksForFileInternal(repoId, filePath);
            writer.commit();
        } catch (IOException e) {
            throw new StorageException("Failed to delete Lucene docs for " + filePath + ": " + e.getMessage(), e);
        }
    }

    private void deleteChunksForFileInternal(String repoId, String filePath) throws IOException {
        writer.deleteDocuments(new Term("file_key", repoId + "::" + filePath));
    }

    public List<KeywordHit> search(String repoId,
                                   String queryText,
                                   String languageFilter,
                                   String chunkTypeFilter,
                                   String pathPrefix,
                                   int limit) {
        List<String> queryTokens = LocalSemanticEmbeddingProvider.tokenizeCodeAndProse(queryText);
        if (queryTokens.isEmpty()) {
            return List.of();
        }

        try (DirectoryReader reader = DirectoryReader.open(directory)) {
            if (reader.numDocs() == 0) {
                return List.of();
            }
            IndexSearcher searcher = new IndexSearcher(reader);

            BooleanQuery.Builder textQuery = new BooleanQuery.Builder();
            for (String tok : queryTokens) {
                textQuery.add(new BoostQuery(new TermQuery(new Term("symbol_tokens", tok)), 3.0f), BooleanClause.Occur.SHOULD);
                textQuery.add(new BoostQuery(new TermQuery(new Term("signature_tokens", tok)), 2.0f), BooleanClause.Occur.SHOULD);
                textQuery.add(new BoostQuery(new TermQuery(new Term("path_tokens", tok)), 1.6f), BooleanClause.Occur.SHOULD);
                textQuery.add(new TermQuery(new Term("body_tokens", tok)), BooleanClause.Occur.SHOULD);
            }

            BooleanQuery.Builder fullQuery = new BooleanQuery.Builder();
            fullQuery.add(new TermQuery(new Term("repo_id", repoId)), BooleanClause.Occur.FILTER);
            if (languageFilter != null && !languageFilter.isBlank()) {
                fullQuery.add(new TermQuery(new Term("language", languageFilter.trim().toLowerCase(Locale.ROOT))), BooleanClause.Occur.FILTER);
            }
            if (chunkTypeFilter != null && !chunkTypeFilter.isBlank()) {
                fullQuery.add(new TermQuery(new Term("chunk_type", chunkTypeFilter.trim().toUpperCase(Locale.ROOT))), BooleanClause.Occur.FILTER);
            }
            fullQuery.add(textQuery.build(), BooleanClause.Occur.MUST);

            int fetchLimit = (pathPrefix != null && !pathPrefix.isBlank()) ? Math.max(limit * 4, 40) : limit;
            TopDocs topDocs = searcher.search(fullQuery.build(), fetchLimit);
            List<KeywordHit> hits = new ArrayList<>();
            for (ScoreDoc sd : topDocs.scoreDocs) {
                Document doc = searcher.storedFields().document(sd.doc);
                if (pathPrefix != null && !pathPrefix.isBlank()) {
                    String path = doc.get("file_path");
                    if (path == null || !path.startsWith(pathPrefix)) {
                        continue;
                    }
                }
                hits.add(new KeywordHit(doc.get("chunk_id"), sd.score));
                if (hits.size() >= limit) {
                    break;
                }
            }
            return hits;
        } catch (IOException e) {
            throw new StorageException("Lucene keyword search failed: " + e.getMessage(), e);
        }
    }

    /**
     * Produces space-separated normalized tokens including both original lowercased words and split sub-tokens.
     */
    private static String toCodeTokens(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        List<String> tokens = LocalSemanticEmbeddingProvider.tokenizeCodeAndProse(text);
        StringBuilder sb = new StringBuilder();
        for (String t : tokens) {
            sb.append(t).append(' ');
        }
        for (String rawWord : text.split("[^A-Za-z0-9_]+")) {
            if (!rawWord.isBlank()) {
                sb.append(rawWord.toLowerCase(Locale.ROOT)).append(' ');
            }
        }
        return sb.toString();
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    @Override
    public void close() {
        try {
            writer.close();
            directory.close();
        } catch (IOException ignored) {
        }
    }
}
