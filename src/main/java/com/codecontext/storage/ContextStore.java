package com.codecontext.storage;

import com.codecontext.embedding.VectorMath;
import com.codecontext.model.ChunkType;
import com.codecontext.model.CodeChunk;
import com.codecontext.model.CodeRelation;
import com.codecontext.model.IndexedFileRecord;
import com.codecontext.model.IndexingReport;
import com.codecontext.model.KnowledgeNote;
import com.codecontext.model.RelationType;
import com.codecontext.model.RepositoryInfo;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Relational persistence layer backed by H2 for repositories, files, code chunks,
 * vector embeddings, dependency relations, indexing runs, and reusable knowledge notes.
 */
public class ContextStore {

    private static final TypeReference<List<String>> LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> MAP_TYPE = new TypeReference<>() {
    };

    private final DatabaseManager db;
    private final ObjectMapper mapper;

    public ContextStore(DatabaseManager db) {
        this.db = db;
        this.mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    }

    public void upsertRepository(RepositoryInfo repo) {
        String sql = """
                MERGE INTO repositories (repo_id, name, root_path, ignore_patterns_json, status, last_indexed_at, total_files, total_chunks)
                KEY (repo_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repo.repoId());
            ps.setString(2, repo.name());
            ps.setString(3, repo.rootPath());
            ps.setString(4, toJson(repo.ignorePatterns()));
            ps.setString(5, repo.status());
            ps.setTimestamp(6, repo.lastIndexedAt() != null ? Timestamp.from(repo.lastIndexedAt()) : null);
            ps.setInt(7, repo.totalFiles());
            ps.setInt(8, repo.totalChunks());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new StorageException("Failed to upsert repository " + repo.repoId() + ": " + e.getMessage(), e);
        }
    }

    public Optional<RepositoryInfo> findRepository(String repoId) {
        String sql = "SELECT * FROM repositories WHERE repo_id = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRepository(rs));
                }
                return Optional.empty();
            }
        } catch (SQLException e) {
            throw new StorageException("Failed to load repository " + repoId + ": " + e.getMessage(), e);
        }
    }

    public Optional<RepositoryInfo> findRepositoryByRootPath(String rootPath) {
        String sql = "SELECT * FROM repositories WHERE root_path = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, rootPath);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRepository(rs));
                }
                return Optional.empty();
            }
        } catch (SQLException e) {
            throw new StorageException("Failed to query repository by path: " + e.getMessage(), e);
        }
    }

    public List<RepositoryInfo> listRepositories() {
        String sql = "SELECT * FROM repositories ORDER BY last_indexed_at DESC NULLS LAST, name ASC";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            List<RepositoryInfo> out = new ArrayList<>();
            while (rs.next()) {
                out.add(mapRepository(rs));
            }
            return out;
        } catch (SQLException e) {
            throw new StorageException("Failed to list repositories: " + e.getMessage(), e);
        }
    }

    public Map<String, IndexedFileRecord> getIndexedFilesMap(String repoId) {
        String sql = "SELECT * FROM indexed_files WHERE repo_id = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            Map<String, IndexedFileRecord> map = new LinkedHashMap<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    IndexedFileRecord rec = mapIndexedFile(rs);
                    map.put(rec.filePath(), rec);
                }
            }
            return map;
        } catch (SQLException e) {
            throw new StorageException("Failed to read indexed_files for " + repoId + ": " + e.getMessage(), e);
        }
    }

    public void replaceFileChunksAndRelations(IndexedFileRecord fileRecord,
                                              List<CodeChunk> chunks,
                                              List<CodeRelation> relations) {
        try (Connection conn = db.getConnection()) {
            conn.setAutoCommit(false);
            try {
                deleteFileArtifacts(conn, fileRecord.repoId(), fileRecord.filePath());

                try (PreparedStatement ps = conn.prepareStatement("""
                        MERGE INTO indexed_files (repo_id, file_path, language, sha256_hash, last_modified_ms, size_bytes, status, error_message, chunk_count, indexed_at)
                        KEY (repo_id, file_path)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)) {
                    ps.setString(1, fileRecord.repoId());
                    ps.setString(2, fileRecord.filePath());
                    ps.setString(3, fileRecord.language());
                    ps.setString(4, fileRecord.sha256Hash());
                    ps.setLong(5, fileRecord.lastModifiedEpochMs());
                    ps.setLong(6, fileRecord.sizeBytes());
                    ps.setString(7, fileRecord.status());
                    ps.setString(8, fileRecord.errorMessage());
                    ps.setInt(9, fileRecord.chunkCount());
                    ps.setTimestamp(10, Timestamp.from(fileRecord.indexedAt()));
                    ps.executeUpdate();
                }

                if (!chunks.isEmpty()) {
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO code_chunks (
                                id, repo_id, file_path, language, chunk_type, symbol_name, qualified_name,
                                parent_symbol, start_line, end_line, signature, docstring,
                                annotations_json, modifiers_json, imports_json, source_code,
                                content_hash, metadata_json, embedding
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """)) {
                        for (CodeChunk chunk : chunks) {
                            ps.setString(1, chunk.id());
                            ps.setString(2, chunk.repoId());
                            ps.setString(3, chunk.filePath());
                            ps.setString(4, chunk.language());
                            ps.setString(5, chunk.chunkType().name());
                            ps.setString(6, chunk.symbolName());
                            ps.setString(7, chunk.qualifiedName());
                            ps.setString(8, chunk.parentSymbol());
                            ps.setInt(9, chunk.startLine());
                            ps.setInt(10, chunk.endLine());
                            ps.setString(11, chunk.signature());
                            ps.setString(12, chunk.docstring());
                            ps.setString(13, toJson(chunk.annotations()));
                            ps.setString(14, toJson(chunk.modifiers()));
                            ps.setString(15, toJson(chunk.imports()));
                            ps.setString(16, chunk.sourceCode());
                            ps.setString(17, chunk.contentHash());
                            ps.setString(18, toJson(chunk.metadata()));
                            ps.setBytes(19, VectorMath.toBytes(chunk.embedding()));
                            ps.addBatch();
                        }
                        ps.executeBatch();
                    }
                }

                if (!relations.isEmpty()) {
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO code_relations (
                                id, repo_id, source_chunk_id, source_symbol, source_file_path,
                                relation_type, target_symbol, line_number
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                            """)) {
                        for (CodeRelation rel : relations) {
                            ps.setString(1, rel.id());
                            ps.setString(2, rel.repoId());
                            ps.setString(3, rel.sourceChunkId());
                            ps.setString(4, rel.sourceSymbol());
                            ps.setString(5, rel.sourceFilePath());
                            ps.setString(6, rel.relationType().name());
                            ps.setString(7, rel.targetSymbol());
                            ps.setInt(8, rel.lineNumber());
                            ps.addBatch();
                        }
                        ps.executeBatch();
                    }
                }

                conn.commit();
            } catch (Exception ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new StorageException("Failed to persist chunks for " + fileRecord.filePath() + ": " + e.getMessage(), e);
        }
    }

    public void deleteFile(String repoId, String filePath) {
        try (Connection conn = db.getConnection()) {
            conn.setAutoCommit(false);
            try {
                deleteFileArtifacts(conn, repoId, filePath);
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM indexed_files WHERE repo_id = ? AND file_path = ?")) {
                    ps.setString(1, repoId);
                    ps.setString(2, filePath);
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (Exception ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new StorageException("Failed to delete file " + filePath + ": " + e.getMessage(), e);
        }
    }

    private void deleteFileArtifacts(Connection conn, String repoId, String filePath) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM code_relations WHERE repo_id = ? AND source_file_path = ?")) {
            ps.setString(1, repoId);
            ps.setString(2, filePath);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM code_chunks WHERE repo_id = ? AND file_path = ?")) {
            ps.setString(1, repoId);
            ps.setString(2, filePath);
            ps.executeUpdate();
        }
    }

    public Optional<CodeChunk> findChunkById(String chunkId) {
        String sql = "SELECT * FROM code_chunks WHERE id = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, chunkId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapChunk(rs));
                }
                return Optional.empty();
            }
        } catch (SQLException e) {
            throw new StorageException("Failed to load chunk " + chunkId + ": " + e.getMessage(), e);
        }
    }

    public List<CodeChunk> findChunksByRepo(String repoId, String languageFilter, String chunkTypeFilter, String pathPrefix) {
        StringBuilder sql = new StringBuilder("SELECT * FROM code_chunks WHERE repo_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(repoId);

        if (languageFilter != null && !languageFilter.isBlank()) {
            sql.append(" AND LOWER(language) = LOWER(?)");
            params.add(languageFilter.trim());
        }
        if (chunkTypeFilter != null && !chunkTypeFilter.isBlank()) {
            sql.append(" AND UPPER(chunk_type) = UPPER(?)");
            params.add(chunkTypeFilter.trim());
        }
        if (pathPrefix != null && !pathPrefix.isBlank()) {
            sql.append(" AND file_path LIKE ?");
            params.add(pathPrefix + "%");
        }

        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            List<CodeChunk> list = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapChunk(rs));
                }
            }
            return list;
        } catch (SQLException e) {
            throw new StorageException("Failed to query chunks for repo " + repoId + ": " + e.getMessage(), e);
        }
    }

    public List<CodeChunk> findChunksBySymbol(String repoId, String symbol) {
        String sql = """
                SELECT * FROM code_chunks
                WHERE repo_id = ?
                  AND (LOWER(symbol_name) = LOWER(?) OR LOWER(qualified_name) = LOWER(?) OR LOWER(qualified_name) LIKE LOWER(?))
                ORDER BY start_line ASC
                """;
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            ps.setString(2, symbol);
            ps.setString(3, symbol);
            ps.setString(4, "%." + symbol);
            List<CodeChunk> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapChunk(rs));
                }
            }
            return out;
        } catch (SQLException e) {
            throw new StorageException("Failed to find chunks by symbol: " + e.getMessage(), e);
        }
    }

    public List<CodeChunk> findChunksByFile(String repoId, String filePath) {
        String sql = "SELECT * FROM code_chunks WHERE repo_id = ? AND file_path = ? ORDER BY start_line ASC";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            ps.setString(2, filePath);
            List<CodeChunk> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapChunk(rs));
                }
            }
            return out;
        } catch (SQLException e) {
            throw new StorageException("Failed to load chunks for file " + filePath + ": " + e.getMessage(), e);
        }
    }

    public List<CodeRelation> findOutgoingRelations(String repoId, String sourceChunkId) {
        String sql = "SELECT * FROM code_relations WHERE repo_id = ? AND source_chunk_id = ? ORDER BY line_number ASC";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            ps.setString(2, sourceChunkId);
            return readRelations(ps);
        } catch (SQLException e) {
            throw new StorageException("Failed to read outgoing relations: " + e.getMessage(), e);
        }
    }

    public List<CodeRelation> findIncomingRelations(String repoId, String symbolName, String qualifiedName) {
        String sql = """
                SELECT * FROM code_relations
                WHERE repo_id = ?
                  AND (LOWER(target_symbol) = LOWER(?)
                       OR LOWER(target_symbol) = LOWER(?)
                       OR LOWER(target_symbol) LIKE LOWER(?))
                ORDER BY source_file_path ASC, line_number ASC
                """;
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            ps.setString(2, symbolName);
            ps.setString(3, qualifiedName != null ? qualifiedName : symbolName);
            ps.setString(4, "%." + symbolName);
            return readRelations(ps);
        } catch (SQLException e) {
            throw new StorageException("Failed to read incoming relations: " + e.getMessage(), e);
        }
    }

    public void saveKnowledgeNote(KnowledgeNote note) {
        String sql = """
                MERGE INTO knowledge_notes (
                    id, repo_id, title, category, content, tags_json, related_files_json,
                    related_symbols_json, confidence_score, usage_count, helpful_votes, created_at, updated_at
                ) KEY (id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, note.id());
            ps.setString(2, note.repoId());
            ps.setString(3, note.title());
            ps.setString(4, note.category());
            ps.setString(5, note.content());
            ps.setString(6, toJson(note.tags()));
            ps.setString(7, toJson(note.relatedFiles()));
            ps.setString(8, toJson(note.relatedSymbols()));
            ps.setDouble(9, note.confidenceScore());
            ps.setInt(10, note.usageCount());
            ps.setInt(11, note.helpfulVotes());
            ps.setTimestamp(12, Timestamp.from(note.createdAt()));
            ps.setTimestamp(13, Timestamp.from(note.updatedAt()));
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new StorageException("Failed to save knowledge note: " + e.getMessage(), e);
        }
    }

    public Optional<KnowledgeNote> findKnowledgeNoteById(String noteId) {
        String sql = "SELECT * FROM knowledge_notes WHERE id = ?";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, noteId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapNote(rs));
                }
                return Optional.empty();
            }
        } catch (SQLException e) {
            throw new StorageException("Failed to find knowledge note: " + e.getMessage(), e);
        }
    }

    public List<KnowledgeNote> listKnowledgeNotes(String repoId) {
        String sql = "SELECT * FROM knowledge_notes WHERE repo_id = ? ORDER BY confidence_score DESC, updated_at DESC";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            List<KnowledgeNote> notes = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    notes.add(mapNote(rs));
                }
            }
            return notes;
        } catch (SQLException e) {
            throw new StorageException("Failed to list knowledge notes: " + e.getMessage(), e);
        }
    }

    public void saveIndexingRun(IndexingReport report) {
        String sql = """
                INSERT INTO indexing_runs (
                    run_id, repo_id, root_path, status, files_scanned, files_indexed,
                    files_skipped_unchanged, files_deleted, files_unsupported, files_failed,
                    chunks_created, relations_created, duration_ms, completed_at, report_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, report.runId());
            ps.setString(2, report.repoId());
            ps.setString(3, report.rootPath());
            ps.setString(4, report.status());
            ps.setInt(5, report.filesScanned());
            ps.setInt(6, report.filesIndexed());
            ps.setInt(7, report.filesSkippedUnchanged());
            ps.setInt(8, report.filesDeleted());
            ps.setInt(9, report.filesUnsupported());
            ps.setInt(10, report.filesFailed());
            ps.setInt(11, report.chunksCreated());
            ps.setInt(12, report.relationsCreated());
            ps.setLong(13, report.durationMs());
            ps.setTimestamp(14, Timestamp.from(report.completedAt()));
            ps.setString(15, mapper.writeValueAsString(report));
            ps.executeUpdate();
        } catch (Exception e) {
            throw new StorageException("Failed to persist indexing run: " + e.getMessage(), e);
        }
    }

    public Optional<IndexingReport> findLatestIndexingRun(String repoId) {
        String sql = "SELECT report_json FROM indexing_runs WHERE repo_id = ? ORDER BY completed_at DESC LIMIT 1";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapper.readValue(rs.getString("report_json"), IndexingReport.class));
                }
                return Optional.empty();
            }
        } catch (Exception e) {
            throw new StorageException("Failed to load latest indexing run: " + e.getMessage(), e);
        }
    }

    public Map<String, Integer> countFilesByLanguage(String repoId) {
        return countGroup(repoId, "SELECT language, COUNT(*) AS cnt FROM indexed_files WHERE repo_id = ? AND status = 'INDEXED' GROUP BY language");
    }

    public Map<String, Integer> countChunksByType(String repoId) {
        return countGroup(repoId, "SELECT chunk_type, COUNT(*) AS cnt FROM code_chunks WHERE repo_id = ? GROUP BY chunk_type");
    }

    public int countRelations(String repoId) {
        return countScalar("SELECT COUNT(*) FROM code_relations WHERE repo_id = ?", repoId);
    }

    public int countChunks(String repoId) {
        return countScalar("SELECT COUNT(*) FROM code_chunks WHERE repo_id = ?", repoId);
    }

    public int countIndexedFiles(String repoId) {
        return countScalar("SELECT COUNT(*) FROM indexed_files WHERE repo_id = ? AND status = 'INDEXED'", repoId);
    }

    public int countKnowledgeNotes(String repoId) {
        return countScalar("SELECT COUNT(*) FROM knowledge_notes WHERE repo_id = ?", repoId);
    }

    public List<IndexedFileRecord> findFailedFiles(String repoId) {
        String sql = "SELECT * FROM indexed_files WHERE repo_id = ? AND status <> 'INDEXED' ORDER BY file_path ASC";
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            List<IndexedFileRecord> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapIndexedFile(rs));
                }
            }
            return out;
        } catch (SQLException e) {
            throw new StorageException("Failed to read failed files: " + e.getMessage(), e);
        }
    }

    private Map<String, Integer> countGroup(String repoId, String sql) {
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            Map<String, Integer> map = new LinkedHashMap<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    map.put(rs.getString(1), rs.getInt(2));
                }
            }
            return map;
        } catch (SQLException e) {
            throw new StorageException("Failed to compute grouped counts: " + e.getMessage(), e);
        }
    }

    private int countScalar(String sql, String repoId) {
        try (Connection conn = db.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, repoId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            throw new StorageException("Failed to compute scalar count: " + e.getMessage(), e);
        }
    }

    private List<CodeRelation> readRelations(PreparedStatement ps) throws SQLException {
        List<CodeRelation> list = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new CodeRelation(
                        rs.getString("id"),
                        rs.getString("repo_id"),
                        rs.getString("source_chunk_id"),
                        rs.getString("source_symbol"),
                        rs.getString("source_file_path"),
                        RelationType.valueOf(rs.getString("relation_type")),
                        rs.getString("target_symbol"),
                        rs.getInt("line_number")
                ));
            }
        }
        return list;
    }

    private RepositoryInfo mapRepository(ResultSet rs) throws SQLException {
        Timestamp ts = rs.getTimestamp("last_indexed_at");
        return new RepositoryInfo(
                rs.getString("repo_id"),
                rs.getString("name"),
                rs.getString("root_path"),
                fromJsonList(rs.getString("ignore_patterns_json")),
                rs.getString("status"),
                ts != null ? ts.toInstant() : null,
                rs.getInt("total_files"),
                rs.getInt("total_chunks")
        );
    }

    private IndexedFileRecord mapIndexedFile(ResultSet rs) throws SQLException {
        return new IndexedFileRecord(
                rs.getString("repo_id"),
                rs.getString("file_path"),
                rs.getString("language"),
                rs.getString("sha256_hash"),
                rs.getLong("last_modified_ms"),
                rs.getLong("size_bytes"),
                rs.getString("status"),
                rs.getString("error_message"),
                rs.getInt("chunk_count"),
                rs.getTimestamp("indexed_at").toInstant()
        );
    }

    private CodeChunk mapChunk(ResultSet rs) throws SQLException {
        return new CodeChunk(
                rs.getString("id"),
                rs.getString("repo_id"),
                rs.getString("file_path"),
                rs.getString("language"),
                ChunkType.valueOf(rs.getString("chunk_type")),
                rs.getString("symbol_name"),
                rs.getString("qualified_name"),
                rs.getString("parent_symbol"),
                rs.getInt("start_line"),
                rs.getInt("end_line"),
                rs.getString("signature"),
                rs.getString("docstring"),
                fromJsonList(rs.getString("annotations_json")),
                fromJsonList(rs.getString("modifiers_json")),
                fromJsonList(rs.getString("imports_json")),
                rs.getString("source_code"),
                rs.getString("content_hash"),
                fromJsonMap(rs.getString("metadata_json")),
                VectorMath.fromBytes(rs.getBytes("embedding"))
        );
    }

    private KnowledgeNote mapNote(ResultSet rs) throws SQLException {
        return new KnowledgeNote(
                rs.getString("id"),
                rs.getString("repo_id"),
                rs.getString("title"),
                rs.getString("category"),
                rs.getString("content"),
                fromJsonList(rs.getString("tags_json")),
                fromJsonList(rs.getString("related_files_json")),
                fromJsonList(rs.getString("related_symbols_json")),
                rs.getDouble("confidence_score"),
                rs.getInt("usage_count"),
                rs.getInt("helpful_votes"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value == null ? List.of() : value);
        } catch (Exception e) {
            return "[]";
        }
    }

    private List<String> fromJsonList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return mapper.readValue(json, LIST_TYPE);
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, String> fromJsonMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return mapper.readValue(json, MAP_TYPE);
        } catch (Exception e) {
            return Map.of();
        }
    }
}
