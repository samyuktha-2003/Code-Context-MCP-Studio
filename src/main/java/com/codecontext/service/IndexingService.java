package com.codecontext.service;

import com.codecontext.config.ServerConfig;
import com.codecontext.embedding.EmbeddingException;
import com.codecontext.embedding.EmbeddingProvider;
import com.codecontext.model.CodeChunk;
import com.codecontext.model.IndexedFileRecord;
import com.codecontext.model.IndexingReport;
import com.codecontext.model.IndexingStatus;
import com.codecontext.model.RepositoryInfo;
import com.codecontext.parser.ParseResult;
import com.codecontext.parser.ParserRegistry;
import com.codecontext.scanner.RepositoryScanner;
import com.codecontext.scanner.ScannedFile;
import com.codecontext.storage.ContextStore;
import com.codecontext.storage.LuceneKeywordIndex;
import com.codecontext.storage.StorageException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Orchestrates repository scanning, incremental change detection, AST parsing,
 * embedding generation, and H2 + Lucene synchronization.
 */
public class IndexingService {

    private static final Logger LOG = LoggerFactory.getLogger(IndexingService.class);

    private final ServerConfig config;
    private final RepositoryScanner scanner;
    private final ParserRegistry parserRegistry;
    private final EmbeddingProvider embeddingProvider;
    private final ContextStore store;
    private final LuceneKeywordIndex luceneIndex;

    public IndexingService(ServerConfig config,
                           RepositoryScanner scanner,
                           ParserRegistry parserRegistry,
                           EmbeddingProvider embeddingProvider,
                           ContextStore store,
                           LuceneKeywordIndex luceneIndex) {
        this.config = config;
        this.scanner = scanner;
        this.parserRegistry = parserRegistry;
        this.embeddingProvider = embeddingProvider;
        this.store = store;
        this.luceneIndex = luceneIndex;
    }

    public IndexingReport configureAndIndex(Path repoPath,
                                            String customName,
                                            List<String> extraIgnorePatterns,
                                            boolean forceReindex) {
        long startedAtMs = System.currentTimeMillis();
        Path normalizedRoot = repoPath.toAbsolutePath().normalize();
        String repoId = deriveRepoId(normalizedRoot);
        String repoName = (customName != null && !customName.isBlank())
                ? customName.trim()
                : normalizedRoot.getFileName() != null ? normalizedRoot.getFileName().toString() : "repository";

        List<String> effectiveIgnores = new ArrayList<>();
        if (config.extraIgnorePatterns() != null) {
            effectiveIgnores.addAll(config.extraIgnorePatterns());
        }
        if (extraIgnorePatterns != null) {
            effectiveIgnores.addAll(extraIgnorePatterns);
        }

        store.upsertRepository(new RepositoryInfo(
                repoId, repoName, normalizedRoot.toString(), effectiveIgnores,
                "INDEXING", null, 0, 0
        ));

        return runIndex(repoId, repoName, normalizedRoot, effectiveIgnores, forceReindex, startedAtMs);
    }

    public IndexingReport syncRepository(String repoIdOrPath, boolean forceReindex) {
        long startedAtMs = System.currentTimeMillis();
        RepositoryInfo repo = resolveRepository(repoIdOrPath)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Repository is not configured yet: '" + repoIdOrPath + "'. Call configure_and_index_repository first."));

        return runIndex(
                repo.repoId(),
                repo.name(),
                Path.of(repo.rootPath()),
                repo.ignorePatterns(),
                forceReindex,
                startedAtMs
        );
    }

    public Optional<RepositoryInfo> resolveRepository(String repoIdOrPath) {
        if (repoIdOrPath == null || repoIdOrPath.isBlank()) {
            List<RepositoryInfo> all = store.listRepositories();
            return all.isEmpty() ? Optional.empty() : Optional.of(all.get(0));
        }
        Optional<RepositoryInfo> byId = store.findRepository(repoIdOrPath.trim());
        if (byId.isPresent()) {
            return byId;
        }
        String normalized = Path.of(repoIdOrPath).toAbsolutePath().normalize().toString();
        return store.findRepositoryByRootPath(normalized);
    }

    public IndexingStatus getStatus(String repoIdOrPath) {
        RepositoryInfo repo = resolveRepository(repoIdOrPath)
                .orElseThrow(() -> new IllegalArgumentException(
                        "No indexed repository found matching '" + repoIdOrPath + "'."));

        String repoId = repo.repoId();
        return new IndexingStatus(
                repo,
                store.countFilesByLanguage(repoId),
                store.countChunksByType(repoId),
                store.countRelations(repoId),
                store.countKnowledgeNotes(repoId),
                store.findFailedFiles(repoId).size(),
                store.findFailedFiles(repoId),
                store.findLatestIndexingRun(repoId).orElse(null),
                embeddingProvider.name(),
                Instant.now()
        );
    }

    public List<RepositoryInfo> listRepositories() {
        return store.listRepositories();
    }

    private IndexingReport runIndex(String repoId,
                                    String repoName,
                                    Path rootPath,
                                    List<String> ignorePatterns,
                                    boolean forceReindex,
                                    long startedAtMs) {
        String runId = UUID.randomUUID().toString().substring(0, 12);
        List<IndexingReport.FileFailure> failures = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        RepositoryScanner.ScanOutcome scanOutcome;
        try {
            scanOutcome = scanner.scan(rootPath, ignorePatterns);
        } catch (IOException e) {
            IndexingReport failedReport = new IndexingReport(
                    runId, repoId, rootPath.toString(), "FAILED",
                    0, 0, 0, 0, 0, 1, 0, 0,
                    System.currentTimeMillis() - startedAtMs,
                    Instant.now(),
                    List.of(new IndexingReport.FileFailure(rootPath.toString(), e.getMessage())),
                    List.of()
            );
            safeSaveFailedRun(repoId, repoName, rootPath, ignorePatterns, failedReport);
            throw new IllegalStateException("Repository scan failed: " + e.getMessage(), e);
        }

        for (RepositoryScanner.FailedScan readFail : scanOutcome.readFailures()) {
            failures.add(new IndexingReport.FileFailure(readFail.relativePath(), readFail.reason()));
            store.replaceFileChunksAndRelations(new IndexedFileRecord(
                    repoId, readFail.relativePath(), "unknown", "",
                    0L, 0L, "FAILED", readFail.reason(), 0, Instant.now()
            ), List.of(), List.of());
            luceneIndex.deleteChunksForFile(repoId, readFail.relativePath());
        }

        Map<String, IndexedFileRecord> existingFiles = store.getIndexedFilesMap(repoId);
        Set<String> seenSupportedPaths = new HashSet<>();

        int filesIndexed = 0;
        int filesSkippedUnchanged = 0;
        int chunksCreated = 0;
        int relationsCreated = 0;

        for (ScannedFile file : scanOutcome.supportedFiles()) {
            seenSupportedPaths.add(file.relativePath());
            IndexedFileRecord previous = existingFiles.get(file.relativePath());

            if (!forceReindex && previous != null
                    && "INDEXED".equals(previous.status())
                    && previous.sha256Hash().equals(file.sha256Hash())) {
                filesSkippedUnchanged++;
                continue;
            }

            try {
                ParseResult parseResult = parserRegistry.parse(repoId, file);
                if (parseResult.warningMessage() != null && !parseResult.warningMessage().isBlank()) {
                    warnings.add(file.relativePath() + ": " + parseResult.warningMessage());
                }

                List<CodeChunk> embeddedChunks = new ArrayList<>(parseResult.chunks().size());
                for (CodeChunk chunk : parseResult.chunks()) {
                    float[] vector = embeddingProvider.embed(chunk.embeddingText());
                    embeddedChunks.add(chunk.withEmbedding(vector));
                }

                IndexedFileRecord fileRecord = new IndexedFileRecord(
                        repoId,
                        file.relativePath(),
                        file.language(),
                        file.sha256Hash(),
                        file.lastModifiedEpochMs(),
                        file.sizeBytes(),
                        "INDEXED",
                        parseResult.warningMessage(),
                        embeddedChunks.size(),
                        Instant.now()
                );

                store.replaceFileChunksAndRelations(fileRecord, embeddedChunks, parseResult.relations());
                luceneIndex.indexChunksForFile(repoId, file.relativePath(), embeddedChunks);

                filesIndexed++;
                chunksCreated += embeddedChunks.size();
                relationsCreated += parseResult.relations().size();
            } catch (EmbeddingException | StorageException e) {
                LOG.error("Failed indexing file {}: {}", file.relativePath(), e.getMessage());
                failures.add(new IndexingReport.FileFailure(file.relativePath(), e.getMessage()));
                try {
                    store.replaceFileChunksAndRelations(new IndexedFileRecord(
                            repoId, file.relativePath(), file.language(), file.sha256Hash(),
                            file.lastModifiedEpochMs(), file.sizeBytes(),
                            "FAILED", e.getMessage(), 0, Instant.now()
                    ), List.of(), List.of());
                    luceneIndex.deleteChunksForFile(repoId, file.relativePath());
                } catch (StorageException ignored) {
                    // Storage itself failed; error is already captured in failures list
                }
            }
        }

        // Clean up files deleted from disk or newly ignored
        int filesDeleted = 0;
        Set<String> readFailedPaths = new HashSet<>();
        for (RepositoryScanner.FailedScan rf : scanOutcome.readFailures()) {
            readFailedPaths.add(rf.relativePath());
        }
        for (String previousPath : existingFiles.keySet()) {
            if (!seenSupportedPaths.contains(previousPath) && !readFailedPaths.contains(previousPath)) {
                store.deleteFile(repoId, previousPath);
                luceneIndex.deleteChunksForFile(repoId, previousPath);
                filesDeleted++;
            }
        }

        int totalFiles = store.countIndexedFiles(repoId);
        int totalChunks = store.countChunks(repoId);
        String finalStatus = failures.isEmpty() ? "READY" : (totalFiles > 0 ? "READY_WITH_WARNINGS" : "FAILED");

        store.upsertRepository(new RepositoryInfo(
                repoId, repoName, rootPath.toString(), ignorePatterns,
                finalStatus, Instant.now(), totalFiles, totalChunks
        ));

        int totalScanned = scanOutcome.supportedFiles().size()
                + scanOutcome.unsupportedOrSkipped().size()
                + scanOutcome.readFailures().size();

        IndexingReport report = new IndexingReport(
                runId,
                repoId,
                rootPath.toString(),
                finalStatus,
                totalScanned,
                filesIndexed,
                filesSkippedUnchanged,
                filesDeleted,
                scanOutcome.unsupportedOrSkipped().size(),
                failures.size(),
                chunksCreated,
                relationsCreated,
                System.currentTimeMillis() - startedAtMs,
                Instant.now(),
                failures,
                warnings
        );
        store.saveIndexingRun(report);
        return report;
    }

    private void safeSaveFailedRun(String repoId, String repoName, Path rootPath, List<String> ignorePatterns, IndexingReport report) {
        try {
            store.upsertRepository(new RepositoryInfo(
                    repoId, repoName, rootPath.toString(), ignorePatterns,
                    "FAILED", Instant.now(), store.countIndexedFiles(repoId), store.countChunks(repoId)
            ));
            store.saveIndexingRun(report);
        } catch (Exception ignored) {
        }
    }

    public static String deriveRepoId(Path normalizedRoot) {
        String raw = normalizedRoot.toString().toLowerCase().replace('\\', '/');
        String hash = RepositoryScanner.sha256Hex(raw.getBytes(StandardCharsets.UTF_8)).substring(0, 10);
        String base = normalizedRoot.getFileName() != null
                ? normalizedRoot.getFileName().toString().replaceAll("[^A-Za-z0-9_-]", "-")
                : "repo";
        return base + "-" + hash;
    }
}
