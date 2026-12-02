import React, { useEffect, useState } from 'react';
import { api } from '../api';

export default function McpPlaygroundTab({ selectedRepoId, onError }) {
  const [tools, setTools] = useState([]);
  const [selectedTool, setSelectedTool] = useState('search_code');
  const [argsJson, setArgsJson] = useState('{\n  "query": "hybrid search ranking",\n  "mode": "HYBRID",\n  "topK": 5\n}');
  const [rpcResponse, setRpcResponse] = useState(null);
  const [running, setRunning] = useState(false);

  useEffect(() => {
    api.listMcpTools().then(setTools).catch((err) => onError(err.message));
  }, []);

  function presetArgs(toolName) {
    setSelectedTool(toolName);
    const repoPart = selectedRepoId ? `"repoId": "${selectedRepoId}",\n  ` : '';
    const presets = {
      configure_and_index_repository: `{\n  "repoPath": "c:\\\\mphasis\\\\code_cafe3",\n  "forceReindex": false\n}`,
      sync_repository: `{\n  ${repoPart}"forceReindex": false\n}`,
      get_indexing_status: selectedRepoId ? `{\n  "repoId": "${selectedRepoId}"\n}` : '{}',
      list_repositories: '{}',
      search_code: `{\n  ${repoPart}"query": "AST parser java methods",\n  "mode": "HYBRID",\n  "topK": 5\n}`,
      get_code_chunk_source: `{\n  "chunkId": "PASTE_CHUNK_ID_HERE"\n}`,
      explore_related_code: `{\n  ${repoPart}"target": "SearchService"\n}`,
      save_knowledge_note: `{\n  ${repoPart}"title": "MCP Architecture Note",\n  "category": "architecture",\n  "content": "Spring Boot serves both REST UI and /mcp JSON-RPC 2.0 endpoint."\n}`,
      search_knowledge_notes: `{\n  ${repoPart}"query": "architecture",\n  "topK": 5\n}`,
      rate_knowledge_note: `{\n  "noteId": "PASTE_NOTE_ID",\n  "helpful": true\n}`
    };
    setArgsJson(presets[toolName] || '{}');
  }

  async function executeTool() {
    setRunning(true);
    onError('');
    try {
      const parsedArgs = JSON.parse(argsJson || '{}');
      const rpc = {
        jsonrpc: '2.0',
        id: Date.now(),
        method: 'tools/call',
        params: {
          name: selectedTool,
          arguments: parsedArgs
        }
      };
      const res = await api.callMcpRpc(rpc);
      setRpcResponse(res);
    } catch (err) {
      onError(err.message);
    } finally {
      setRunning(false);
    }
  }

  async function runHandshake() {
    setRunning(true);
    onError('');
    try {
      const res = await api.callMcpRpc({
        jsonrpc: '2.0',
        id: 1,
        method: 'initialize',
        params: {
          protocolVersion: '2024-11-05',
          clientInfo: { name: 'code-context-web-playground', version: '1.0.0' },
          capabilities: {}
        }
      });
      setRpcResponse(res);
    } catch (err) {
      onError(err.message);
    } finally {
      setRunning(false);
    }
  }

  const stdioSnippet = `{
  "mcpServers": {
    "code-context": {
      "command": "java",
      "args": [
        "-jar",
        "c:\\\\mphasis\\\\code_cafe3\\\\target\\\\code-context-mcp-server-1.0.0.jar",
        "--mcp-stdio"
      ],
      "env": {
        "CODE_CONTEXT_EMBEDDING_PROVIDER": "LOCAL"
      }
    }
  }
}`;

  return (
    <div className="split-pane">
      <div className="card">
        <div className="card-header">
          <div>
            <h3 className="card-title">Live MCP JSON-RPC 2.0 Tool Tester</h3>
            <p className="card-subtitle">Invokes the real <code>POST /mcp</code> protocol endpoint used by AI coding assistants.</p>
          </div>
          <button className="btn btn-sm" onClick={runHandshake} disabled={running}>
            Test Initialize
          </button>
        </div>

        <div className="field mb-12">
          <label>Select MCP Tool ({tools.length} registered)</label>
          <select className="select" value={selectedTool} onChange={(e) => presetArgs(e.target.value)}>
            {tools.map((t) => (
              <option key={t.name} value={t.name}>
                {t.name}
              </option>
            ))}
          </select>
        </div>

        <div className="field mb-12">
          <label>Arguments (JSON)</label>
          <textarea
            className="textarea"
            style={{ minHeight: '150px' }}
            value={argsJson}
            onChange={(e) => setArgsJson(e.target.value)}
          />
        </div>

        <button className="btn btn-primary" onClick={executeTool} disabled={running}>
          {running ? 'Executing MCP Call...' : 'Invoke tools/call'}
        </button>

        {rpcResponse && (
          <div className="mt-16">
            <div className="stat-label mb-12">JSON-RPC Response</div>
            <pre className="code-block" style={{ maxHeight: '360px', overflow: 'auto' }}>
              {JSON.stringify(rpcResponse, null, 2)}
            </pre>
          </div>
        )}
      </div>

      <div className="card">
        <div className="card-header">
          <div>
            <h3 className="card-title">AI Assistant Integration Config</h3>
            <p className="card-subtitle">Connect Antigravity, Claude Desktop, Cursor, or MCP Inspector via STDIO or HTTP.</p>
          </div>
        </div>
        <div className="stat-label">STDIO MCP Client Configuration (mcp_config.json)</div>
        <pre className="code-block">{stdioSnippet}</pre>

        <div className="stat-label mt-16">Available MCP Tools</div>
        <div className="result-list mt-12">
          {tools.map((t) => (
            <div key={t.name} className="stat-card">
              <div className="symbol-name" style={{ fontSize: '13px' }}>{t.name}</div>
              <div className="muted" style={{ fontSize: '12px', marginTop: '4px' }}>{t.description}</div>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
