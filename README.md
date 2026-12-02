# Code Context MCP Server (Java 20 + Spring Boot + React)

A reusable knowledge and semantic code-context layer implementing the **Model Context Protocol (MCP)** over both **STDIO JSON-RPC 2.0** and **HTTP (`/mcp`)**, paired with a **React Developer Console**.

## Architecture & Tech Stack
- **Backend**: Java 20, Spring Boot 3.4.3
- **AST & Structural Code Parsers**:
  - **Java**: `JavaParser` 3.26.3 (full AST for classes, interfaces, records, enums, constructors, methods, Javadoc, annotations, inheritance, method calls, type usages)
  - **Python, TypeScript/JavaScript, Go, SQL, Markdown, YAML/JSON/XML/Properties**: indentation/brace/block structural chunkers + graceful fallback windowing
- **AI / Embedding Models**:
  - **Default Built-in**: `code-semantic-local-v1` (384-dim zero-dependency code-aware semantic vectors with identifier splitting & software concept clustering — works 100% offline)
  - **Optional Local Neural AI (Ollama)**: `nomic-embed-text` or `mxbai-embed-large` via `CODE_CONTEXT_EMBEDDING_PROVIDER=OLLAMA`
  - **Optional Cloud Neural AI (OpenAI-compatible)**: `text-embedding-3-small` via `CODE_CONTEXT_EMBEDDING_PROVIDER=OPENAI`
  - Automatic graceful fallback to `code-semantic-local-v1` when `CODE_CONTEXT_EMBEDDING_FALLBACK=true`
- **Hybrid Search & Storage**:
  - **H2 Database**: stores repositories, SHA-256 incremental file state, code chunks, embeddings, dependency graph edges, indexing runs, and reusable knowledge notes
  - **Apache Lucene 9.12.3**: BM25 keyword search fused with semantic cosine similarity via **Reciprocal Rank Fusion (RRF)**
- **Frontend UI**: React 18 + Vite compiled directly into Spring Boot static assets (`src/main/resources/static`)

## Quick Start

### 1. Build Frontend & Backend
```powershell
cd frontend
npm install
npm run build
cd ..
mvn clean package
```

java -jar target/code-context-mcp-server-1.0.0.jar
```
Open **http://localhost:8080** in your browser.
- **REST API**: `/api/...`
- **MCP HTTP JSON-RPC 2.0**: `POST http://localhost:8080/mcp`

### 3. Run as STDIO MCP Server (Claude Desktop / Antigravity / Cursor / MCP Inspector)
```powershell
java -jar target/code-context-mcp-server-1.0.0.jar --mcp-stdio
```
See `mcp-config.example.json` for client configuration.

### 4. Test with Official MCP Inspector
```powershell
npx @modelcontextprotocol/inspector java -jar target/code-context-mcp-server-1.0.0.jar --mcp-stdio
```

## Exposed MCP Tools (10)
1. `configure_and_index_repository` — Configure & AST-index a local repo
2. `sync_repository` — Incremental SHA-256 diff sync (skips unchanged files, cleans deleted files)
3. `get_indexing_status` — Visibility into languages, chunk types, relations, failures, and AI model
4. `list_repositories` — List configured repositories
5. `search_code` — `HYBRID`, `SEMANTIC`, or `KEYWORD` search with metadata & filters
6. `get_code_chunk_source` — Retrieve complete source code for a chunk or file
7. `explore_related_code` — Traverse outgoing calls/inheritance/imports & incoming callers
8. `save_knowledge_note` — Store reusable architectural/debugging insights
9. `search_knowledge_notes` — Retrieve stored context ranked by relevance + confidence
10. `rate_knowledge_note` — Feedback loop (`helpful` + optional refinement) improving knowledge over time
