package com.codecontext.storage;

import org.h2.jdbcx.JdbcConnectionPool;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Manages the embedded H2 database lifecycle and schema creation.
 */
public class DatabaseManager implements AutoCloseable {

    private final JdbcConnectionPool pool;

    public DatabaseManager(Path dbFilePrefix) {
        try {
            if (dbFilePrefix.getParent() != null) {
                Files.createDirectories(dbFilePrefix.getParent());
            }
            String jdbcUrl = "jdbc:h2:file:" + dbFilePrefix.toAbsolutePath().toString().replace('\\', '/')
                    + ";AUTO_SERVER=FALSE;DB_CLOSE_DELAY=-1";
            this.pool = JdbcConnectionPool.create(jdbcUrl, "sa", "");
            this.pool.setMaxConnections(10);
            initSchema();
        } catch (Exception e) {
            throw new StorageException("Failed to initialize H2 database at " + dbFilePrefix + ": " + e.getMessage(), e);
        }
    }

    /**
     * In-memory database constructor useful for isolated unit tests.
     */
    public DatabaseManager(String inMemoryName) {
        try {
            String jdbcUrl = "jdbc:h2:mem:" + inMemoryName + ";DB_CLOSE_DELAY=-1";
            this.pool = JdbcConnectionPool.create(jdbcUrl, "sa", "");
            this.pool.setMaxConnections(10);
            initSchema();
        } catch (Exception e) {
            throw new StorageException("Failed to initialize in-memory H2 database: " + e.getMessage(), e);
        }
    }

    public Connection getConnection() throws SQLException {
        return pool.getConnection();
    }

    private void initSchema() throws SQLException {
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS repositories (
                        repo_id VARCHAR(64) PRIMARY KEY,
                        name VARCHAR(255) NOT NULL,
                        root_path VARCHAR(2048) NOT NULL,
                        ignore_patterns_json CLOB,
                        status VARCHAR(64) NOT NULL,
                        last_indexed_at TIMESTAMP WITH TIME ZONE,
                        total_files INT DEFAULT 0,
                        total_chunks INT DEFAULT 0
                    )
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS indexed_files (
                        repo_id VARCHAR(64) NOT NULL,
                        file_path VARCHAR(2048) NOT NULL,
                        language VARCHAR(64) NOT NULL,
                        sha256_hash VARCHAR(128) NOT NULL,
                        last_modified_ms BIGINT NOT NULL,
                        size_bytes BIGINT NOT NULL,
                        status VARCHAR(64) NOT NULL,
                        error_message CLOB,
                        chunk_count INT DEFAULT 0,
                        indexed_at TIMESTAMP WITH TIME ZONE NOT NULL,
                        PRIMARY KEY (repo_id, file_path)
                    )
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS code_chunks (
                        id VARCHAR(64) PRIMARY KEY,
                        repo_id VARCHAR(64) NOT NULL,
                        file_path VARCHAR(2048) NOT NULL,
                        language VARCHAR(64) NOT NULL,
                        chunk_type VARCHAR(64) NOT NULL,
                        symbol_name VARCHAR(512) NOT NULL,
                        qualified_name VARCHAR(1024) NOT NULL,
                        parent_symbol VARCHAR(1024),
                        start_line INT NOT NULL,
                        end_line INT NOT NULL,
                        signature CLOB,
                        docstring CLOB,
                        annotations_json CLOB,
                        modifiers_json CLOB,
                        imports_json CLOB,
                        source_code CLOB NOT NULL,
                        content_hash VARCHAR(128) NOT NULL,
                        metadata_json CLOB,
                        embedding BLOB
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_chunks_repo_file ON code_chunks(repo_id, file_path)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_chunks_repo_symbol ON code_chunks(repo_id, symbol_name)");

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS code_relations (
                        id VARCHAR(64) PRIMARY KEY,
                        repo_id VARCHAR(64) NOT NULL,
                        source_chunk_id VARCHAR(64) NOT NULL,
                        source_symbol VARCHAR(1024) NOT NULL,
                        source_file_path VARCHAR(2048) NOT NULL,
                        relation_type VARCHAR(64) NOT NULL,
                        target_symbol VARCHAR(1024) NOT NULL,
                        line_number INT NOT NULL
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_rel_repo_src ON code_relations(repo_id, source_chunk_id)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_rel_repo_target ON code_relations(repo_id, target_symbol)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_rel_repo_file ON code_relations(repo_id, source_file_path)");

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS knowledge_notes (
                        id VARCHAR(64) PRIMARY KEY,
                        repo_id VARCHAR(64) NOT NULL,
                        title VARCHAR(512) NOT NULL,
                        category VARCHAR(128) NOT NULL,
                        content CLOB NOT NULL,
                        tags_json CLOB,
                        related_files_json CLOB,
                        related_symbols_json CLOB,
                        confidence_score DOUBLE DEFAULT 1.0,
                        usage_count INT DEFAULT 0,
                        helpful_votes INT DEFAULT 0,
                        created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                        updated_at TIMESTAMP WITH TIME ZONE NOT NULL
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_notes_repo ON knowledge_notes(repo_id)");

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS indexing_runs (
                        run_id VARCHAR(64) PRIMARY KEY,
                        repo_id VARCHAR(64) NOT NULL,
                        root_path VARCHAR(2048) NOT NULL,
                        status VARCHAR(64) NOT NULL,
                        files_scanned INT NOT NULL,
                        files_indexed INT NOT NULL,
                        files_skipped_unchanged INT NOT NULL,
                        files_deleted INT NOT NULL,
                        files_unsupported INT NOT NULL,
                        files_failed INT NOT NULL,
                        chunks_created INT NOT NULL,
                        relations_created INT NOT NULL,
                        duration_ms BIGINT NOT NULL,
                        completed_at TIMESTAMP WITH TIME ZONE NOT NULL,
                        report_json CLOB NOT NULL
                    )
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_runs_repo_time ON indexing_runs(repo_id, completed_at)");
        }
    }

    @Override
    public void close() {
        pool.dispose();
    }
}
