package com.codecontext.service;

import com.codecontext.config.ServerConfig;
import com.codecontext.embedding.EmbeddingProvider;
import com.codecontext.embedding.EmbeddingProviderFactory;
import com.codecontext.parser.ParserRegistry;
import com.codecontext.scanner.RepositoryScanner;
import com.codecontext.storage.ContextStore;
import com.codecontext.storage.DatabaseManager;
import com.codecontext.storage.LuceneKeywordIndex;

/**
 * Central application facade assembling storage, indexing, search, dependency exploration, and knowledge memory.
 */
public class CodeContextEngine implements AutoCloseable {

    private final ServerConfig config;
    private final DatabaseManager databaseManager;
    private final LuceneKeywordIndex luceneIndex;
    private final ContextStore store;
    private final EmbeddingProvider embeddingProvider;
    private final IndexingService indexingService;
    private final SearchService searchService;
    private final DependencyGraphService dependencyGraphService;
    private final KnowledgeBaseService knowledgeBaseService;

    public CodeContextEngine(ServerConfig config) {
        this(config, EmbeddingProviderFactory.create(config.embeddingConfig()));
    }

    public CodeContextEngine(ServerConfig config, EmbeddingProvider embeddingProvider) {
        this.config = config;
        this.databaseManager = new DatabaseManager(config.databaseFilePrefix());
        this.luceneIndex = new LuceneKeywordIndex(config.luceneDirectory());
        this.store = new ContextStore(databaseManager);
        this.embeddingProvider = embeddingProvider;
        this.indexingService = new IndexingService(
                config,
                new RepositoryScanner(config.maxFileSizeBytes()),
                new ParserRegistry(),
                embeddingProvider,
                store,
                luceneIndex
        );
        this.searchService = new SearchService(store, luceneIndex, embeddingProvider, indexingService);
        this.dependencyGraphService = new DependencyGraphService(store, indexingService);
        this.knowledgeBaseService = new KnowledgeBaseService(store, embeddingProvider, indexingService);
    }

    public ServerConfig config() {
        return config;
    }

    public EmbeddingProvider embeddingProvider() {
        return embeddingProvider;
    }

    public ContextStore store() {
        return store;
    }

    public IndexingService indexingService() {
        return indexingService;
    }

    public SearchService searchService() {
        return searchService;
    }

    public DependencyGraphService dependencyGraphService() {
        return dependencyGraphService;
    }

    public KnowledgeBaseService knowledgeBaseService() {
        return knowledgeBaseService;
    }

    @Override
    public void close() {
        luceneIndex.close();
        databaseManager.close();
    }
}
