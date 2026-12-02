package com.codecontext;

import com.codecontext.config.ServerConfig;
import com.codecontext.embedding.EmbeddingException;
import com.codecontext.embedding.EmbeddingProvider;
import com.codecontext.embedding.EmbeddingProviderFactory;
import com.codecontext.embedding.LocalSemanticEmbeddingProvider;
import com.codecontext.mcp.McpJsonRpcHandler;
import com.codecontext.mcp.McpStdioServer;
import com.codecontext.mcp.McpToolRegistry;
import com.codecontext.model.ChunkType;
import com.codecontext.model.CodeChunk;
import com.codecontext.model.IndexingReport;
import com.codecontext.model.IndexingStatus;
import com.codecontext.model.KnowledgeNote;
import com.codecontext.model.SearchMode;
import com.codecontext.model.SearchRequest;
import com.codecontext.model.SearchResult;
import com.codecontext.service.CodeContextEngine;
import com.codecontext.service.DependencyGraphService;
import com.codecontext.service.KnowledgeBaseService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class CodeContextIntegrationTest {

    @TempDir
    static Path sharedTestDataDir;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("codecontext.data-dir", () -> sharedTestDataDir.resolve("spring-data").toString());
        registry.add("codecontext.embedding-provider", () -> "LOCAL");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void fullEngineLifecycleAstParsingHybridSearchSyncGraphAndKnowledge(@TempDir Path tempRoot) throws Exception {
        Path repoDir = createSampleRepository(tempRoot.resolve("sample-repo"));
        Path dataDir = tempRoot.resolve("engine-data");

        try (CodeContextEngine engine = new CodeContextEngine(ServerConfig.forTesting(repoDir, dataDir))) {
            // 1. Configure and index repository
            IndexingReport report1 = engine.indexingService().configureAndIndex(
                    repoDir, "sample-app", List.of("*.ignored"), false);

            assertThat(report1.filesIndexed()).isEqualTo(4); // AuthService.java, AuthController.java, token_helper.py, schema.sql
            assertThat(report1.filesUnsupported()).isGreaterThanOrEqualTo(2); // logo.png + ignored
            assertThat(report1.filesFailed()).isEqualTo(1); // broken-utf8.java
            assertThat(report1.chunksCreated()).isGreaterThanOrEqualTo(7);
            assertThat(report1.relationsCreated()).isGreaterThan(0);

            // 2. Semantic + Keyword + Hybrid search
            List<SearchResult> semanticHits = engine.searchService().search(
                    new SearchRequest(report1.repoId(), "how does user login validate credentials and issue jwt?",
                            SearchMode.SEMANTIC, null, null, null, 5, true));
            assertThat(semanticHits).isNotEmpty();
            assertThat(semanticHits.get(0).filePath()).contains("Auth");

            List<SearchResult> keywordHits = engine.searchService().search(
                    new SearchRequest(report1.repoId(), "verifyPasswordHash",
                            SearchMode.KEYWORD, "python", null, null, 5, true));
            assertThat(keywordHits).isNotEmpty();
            assertThat(keywordHits.get(0).symbolName()).isEqualTo("verifyPasswordHash");

            List<SearchResult> hybridHits = engine.searchService().search(
                    new SearchRequest(report1.repoId(), "issueJwtToken authenticate user",
                            SearchMode.HYBRID, "java", null, null, 5, true));
            assertThat(hybridHits).isNotEmpty();
            SearchResult topHit = hybridHits.get(0);
            assertThat(topHit.filePath()).isEqualTo("src/main/java/com/example/auth/AuthService.java");
            assertThat(topHit.startLine()).isPositive();

            // 3. Retrieve complete source code for selected result
            CodeChunk fullChunk = engine.searchService().getChunkSource(topHit.chunkId()).orElseThrow();
            assertThat(fullChunk.sourceCode()).contains("JwtToken");
            assertThat(fullChunk.chunkType()).isIn(ChunkType.CLASS, ChunkType.METHOD);

            // 4. Explore code relationships & dependencies
            DependencyGraphService.RelatedCodeGraph graph = engine.dependencyGraphService()
                    .explore(report1.repoId(), "AuthController");
            assertThat(graph.outgoingRelations()).isNotEmpty();
            assertThat(graph.outgoingRelations().stream().anyMatch(r -> r.targetSymbol().contains("AuthService"))).isTrue();

            DependencyGraphService.RelatedCodeGraph serviceGraph = engine.dependencyGraphService()
                    .explore(report1.repoId(), "AuthService");
            assertThat(serviceGraph.incomingRelations()).isNotEmpty();

            // 5. Incremental sync skips unchanged files, detects edits & deletions
            IndexingReport unchangedSync = engine.indexingService().syncRepository(report1.repoId(), false);
            assertThat(unchangedSync.filesIndexed()).isZero();
            assertThat(unchangedSync.filesSkippedUnchanged()).isEqualTo(4);

            Files.writeString(repoDir.resolve("src/main/python/token_helper.py"),
                    Files.readString(repoDir.resolve("src/main/python/token_helper.py"))
                            + "\ndef revokeToken(token_id: str) -> bool:\n    return True\n");
            Files.delete(repoDir.resolve("db/schema.sql"));

            IndexingReport deltaSync = engine.indexingService().syncRepository(report1.repoId(), false);
            assertThat(deltaSync.filesIndexed()).isEqualTo(1);
            assertThat(deltaSync.filesSkippedUnchanged()).isEqualTo(2);
            assertThat(deltaSync.filesDeleted()).isEqualTo(1);

            // 6. Reusable knowledge notes that improve over time
            KnowledgeNote note = engine.knowledgeBaseService().saveNote(
                    report1.repoId(), null,
                    "JWT Auth Flow", "auth",
                    "AuthController delegates login requests to AuthService.authenticate which signs JWT tokens.",
                    List.of("jwt", "login"),
                    List.of("src/main/java/com/example/auth/AuthService.java"),
                    List.of("AuthService", "AuthController")
            );
            KnowledgeNote rated = engine.knowledgeBaseService().rateNote(
                    note.id(), true, "Always rotate signing secret via AuthConfig.");
            assertThat(rated.confidenceScore()).isGreaterThan(1.0);
            assertThat(rated.helpfulVotes()).isEqualTo(1);
            assertThat(rated.content()).contains("AuthConfig");

            List<KnowledgeBaseService.ScoredKnowledgeNote> recalled = engine.knowledgeBaseService()
                    .searchNotes(report1.repoId(), "how does jwt login work?", "", 5);
            assertThat(recalled).hasSize(1);
            assertThat(recalled.get(0).note().usageCount()).isEqualTo(1);

            // 7. Visibility status
            IndexingStatus statusSnapshot = engine.indexingService().getStatus(report1.repoId());
            assertThat(statusSnapshot.filesByLanguage()).containsKey("java");
            assertThat(statusSnapshot.failedFilesCount()).isEqualTo(1);
            assertThat(statusSnapshot.totalKnowledgeNotes()).isEqualTo(1);
        }
    }

    @Test
    void embeddingFailureFallsBackGracefullyWithoutCrashing() {
        EmbeddingProvider failingPrimary = new EmbeddingProvider() {
            @Override public String name() { return "mock-remote"; }
            @Override public int dimension() { return 384; }
            @Override public float[] embed(String text) {
                throw new EmbeddingException("Simulated remote embedding timeout");
            }
        };
        EmbeddingProvider resilient = new EmbeddingProviderFactory.FallbackEmbeddingProvider(
                failingPrimary, new LocalSemanticEmbeddingProvider());

        float[] vector = resilient.embed("authenticate jwt user");
        assertThat(vector).hasSize(384);
        assertThat(resilient.name()).contains("fallback->local-semantic-v1");
    }

    @Test
    void springBootRestAndMcpJsonRpcAndStdioWorkEndToEnd(@TempDir Path tempRoot) throws Exception {
        Path repoDir = createSampleRepository(tempRoot.resolve("mvc-repo"));

        // Test REST API: index + search + ai-info
        String indexBody = objectMapper.writeValueAsString(
                java.util.Map.of("repoPath", repoDir.toString(), "name", "mvc-demo"));
        String indexResp = mockMvc.perform(post("/api/repositories/index")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(indexBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filesIndexed").value(4))
                .andReturn().getResponse().getContentAsString();
        String repoId = objectMapper.readTree(indexResp).get("repoId").asText();

        mockMvc.perform(get("/api/ai-info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeEmbeddingProvider").value("local-semantic-v1"));

        mockMvc.perform(post("/api/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repoId\":\"" + repoId + "\",\"query\":\"authenticate\",\"mode\":\"HYBRID\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resultCount").value(org.hamcrest.Matchers.greaterThan(0)));

        // Test HTTP MCP endpoint (/mcp): initialize, tools/list, tools/call
        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.serverInfo.name").value("code-context-mcp-server"));

        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools.length()").value(10));

        String mcpSearchCall = """
                {
                  "jsonrpc": "2.0",
                  "id": 3,
                  "method": "tools/call",
                  "params": {
                    "name": "search_code",
                    "arguments": {
                      "repoId": "%s",
                      "query": "verifyPasswordHash",
                      "mode": "HYBRID"
                    }
                  }
                }
                """.formatted(repoId);

        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mcpSearchCall))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.structuredContent.results[0].symbolName").value("verifyPasswordHash"));

        // Test STDIO transport loop directly
        try (CodeContextEngine stdioEngine = new CodeContextEngine(
                ServerConfig.forTesting(repoDir, tempRoot.resolve("stdio-data")))) {
            McpToolRegistry registry = new McpToolRegistry(stdioEngine, objectMapper);
            McpJsonRpcHandler handler = new McpJsonRpcHandler(registry, objectMapper);
            McpStdioServer stdioServer = new McpStdioServer(handler, objectMapper);

            String inputLines = """
                    {"jsonrpc":"2.0","id":10,"method":"initialize","params":{}}
                    {"jsonrpc":"2.0","method":"notifications/initialized"}
                    {"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"configure_and_index_repository","arguments":{"repoPath":"%s"}}}
                    """.formatted(repoDir.toString().replace("\\", "\\\\"));

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            stdioServer.runLoop(new ByteArrayInputStream(inputLines.getBytes(StandardCharsets.UTF_8)), out);

            String[] lines = out.toString(StandardCharsets.UTF_8).trim().split("\\R");
            assertThat(lines).hasSize(2); // notification produces no response
            JsonNode indexRpc = objectMapper.readTree(lines[1]);
            assertThat(indexRpc.get("result").get("isError").asBoolean()).isFalse();
            assertThat(indexRpc.get("result").get("structuredContent").get("filesIndexed").asInt()).isEqualTo(4);
        }
    }

    private Path createSampleRepository(Path repoDir) throws Exception {
        Files.createDirectories(repoDir.resolve("src/main/java/com/example/auth"));
        Files.createDirectories(repoDir.resolve("src/main/python"));
        Files.createDirectories(repoDir.resolve("db"));
        Files.createDirectories(repoDir.resolve("assets"));

        Files.writeString(repoDir.resolve(".gitignore"), "*.ignored\n");
        Files.writeString(repoDir.resolve("notes.ignored"), "should be ignored");
        Files.write(repoDir.resolve("assets/logo.png"), new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x00, 0x01});
        Files.write(repoDir.resolve("src/main/java/com/example/auth/Broken.java"),
                new byte[]{(byte) 0xFF, (byte) 0xFE, 0x41, 0x42}); // invalid UTF-8

        Files.writeString(repoDir.resolve("src/main/java/com/example/auth/AuthService.java"), """
                package com.example.auth;

                /**
                 * Authenticates user credentials and issues signed JWT tokens.
                 */
                public class AuthService {

                    public String authenticate(String username, String password) {
                        if (username == null || password == null) {
                            throw new IllegalArgumentException("Missing credentials");
                        }
                        return issueJwtToken(username);
                    }

                    public String issueJwtToken(String subject) {
                        return "jwt-" + subject;
                    }
                }
                """);

        Files.writeString(repoDir.resolve("src/main/java/com/example/auth/AuthController.java"), """
                package com.example.auth;

                public class AuthController {
                    private final AuthService authService = new AuthService();

                    public String login(String user, String pass) {
                        return authService.authenticate(user, pass);
                    }
                }
                """);

        Files.writeString(repoDir.resolve("src/main/python/token_helper.py"), """
                import hashlib

                def verifyPasswordHash(plain: str, expected_hex: str) -> bool:
                    \"\"\"Verifies SHA-256 salted password digest.\"\"\"
                    return hashlib.sha256(plain.encode()).hexdigest() == expected_hex
                """);

        Files.writeString(repoDir.resolve("db/schema.sql"), """
                CREATE TABLE users (
                    id VARCHAR(64) PRIMARY KEY,
                    username VARCHAR(128) NOT NULL
                );
                """);

        return repoDir;
    }
}
