import React, { useState } from 'react';
import { api } from '../api';

export default function RepositoriesTab({
  selectedRepoId,
  status,
  aiInfo,
  onIndexed,
  onError,
  onSuccess
}) {
  const [repoPath, setRepoPath] = useState('c:\\mphasis\\code_cafe3');
  const [repoName, setRepoName] = useState('');
  const [ignorePatterns, setIgnorePatterns] = useState('*.log, *.tmp');
  const [forceReindex, setForceReindex] = useState(false);
  const [busy, setBusy] = useState(false);
  const [lastReport, setLastReport] = useState(null);

  async function handleIndex(e) {
    e.preventDefault();
    setBusy(true);
    onError('');
    try {
      const ignores = ignorePatterns
        .split(',')
        .map((s) => s.trim())
        .filter(Boolean);
      const report = await api.indexRepository({
        repoPath: repoPath.trim(),
        name: repoName.trim() || null,
        ignorePatterns: ignores,
        forceReindex
      });
      setLastReport(report);
      onSuccess(`Indexed ${report.filesIndexed} files (${report.chunksCreated} chunks) in ${report.durationMs} ms.`);
      await onIndexed(report.repoId);
    } catch (err) {
      onError(err.message);
    } finally {
      setBusy(false);
    }
  }

  async function handleSync(force = false) {
    if (!selectedRepoId) return;
    setBusy(true);
    onError('');
    try {
      const report = await api.syncRepository(selectedRepoId, force);
      setLastReport(report);
      onSuccess(
        `Sync complete: ${report.filesIndexed} updated, ${report.filesSkippedUnchanged} unchanged skipped, ${report.filesDeleted} deleted.`
      );
      await onIndexed(selectedRepoId);
    } catch (err) {
      onError(err.message);
    } finally {
      setBusy(false);
    }
  }

  const langEntries = Object.entries(status?.filesByLanguage || {});
  const maxLang = Math.max(1, ...langEntries.map(([, v]) => v));
  const chunkEntries = Object.entries(status?.chunksByType || {});
  const maxChunk = Math.max(1, ...chunkEntries.map(([, v]) => v));
  const activeReport = lastReport || status?.lastRun;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '18px' }}>
      <div className="card">
        <div className="card-header">
          <div>
            <h2 className="card-title">Configure &amp; Index Local Repository</h2>
            <p className="card-subtitle">
              Scans source files, parses AST boundaries, extracts relationships, and builds Lucene BM25 + semantic vector indexes.
            </p>
          </div>
          {selectedRepoId && (
            <div className="gap-8">
              <button className="btn" disabled={busy} onClick={() => handleSync(false)}>
                Incremental Sync
              </button>
              <button className="btn" disabled={busy} onClick={() => handleSync(true)}>
                Force Re-index
              </button>
            </div>
          )}
        </div>

        <form onSubmit={handleIndex} className="form-row">
          <div className="field" style={{ flex: 2, minWidth: '260px' }}>
            <label>Repository Directory Path</label>
            <input
              className="input"
              value={repoPath}
              onChange={(e) => setRepoPath(e.target.value)}
              placeholder="e.g. C:\projects\my-service"
              required
            />
          </div>
          <div className="field">
            <label>Display Name (optional)</label>
            <input
              className="input"
              value={repoName}
              onChange={(e) => setRepoName(e.target.value)}
              placeholder="e.g. payments-api"
            />
          </div>
          <div className="field">
            <label>Extra Ignore Globs</label>
            <input
              className="input"
              value={ignorePatterns}
              onChange={(e) => setIgnorePatterns(e.target.value)}
              placeholder="*.log, dist/**"
            />
          </div>
          <label style={{ display: 'flex', alignItems: 'center', gap: '6px', fontSize: '13px', paddingBottom: '8px', cursor: 'pointer' }}>
            <input
              type="checkbox"
              checked={forceReindex}
              onChange={(e) => setForceReindex(e.target.checked)}
            />
            Force full
          </label>
          <button className="btn btn-primary" type="submit" disabled={busy}>
            {busy ? 'Indexing...' : 'Index Repository'}
          </button>
        </form>
      </div>

      {aiInfo && (
        <div className="card">
          <div className="card-header" style={{ marginBottom: '6px' }}>
            <div>
              <h3 className="card-title">Active AI &amp; Retrieval Pipeline</h3>
              <p className="card-subtitle">
                Default model works 100% locally with zero API keys; plug in Ollama (<code>nomic-embed-text</code>) or OpenAI seamlessly.
              </p>
            </div>
            <span className="pill emerald">{aiInfo.activeEmbeddingProvider}</span>
          </div>
          <div className="gap-8 mt-12">
            <span className="pill accent">Vector Dimension: {aiInfo.embeddingDimension}</span>
            <span className="pill cyan">Hybrid Fusion: Cosine + Lucene BM25 + RRF</span>
            <span className="pill">MCP Tools: {aiInfo.mcpToolCount}</span>
            <span className="pill">Storage: H2 + Apache Lucene 9.12</span>
          </div>
        </div>
      )}

      {status && (
        <>
          <div className="grid-4">
            <div className="stat-card">
              <div className="stat-label">Indexed Files</div>
              <div className="stat-value">{status.repository?.totalFiles ?? 0}</div>
            </div>
            <div className="stat-card">
              <div className="stat-label">Structural Chunks</div>
              <div className="stat-value">{status.repository?.totalChunks ?? 0}</div>
            </div>
            <div className="stat-card">
              <div className="stat-label">Code Relations</div>
              <div className="stat-value">{status.totalRelations ?? 0}</div>
            </div>
            <div className="stat-card">
              <div className="stat-label">Knowledge Notes</div>
              <div className="stat-value">{status.totalKnowledgeNotes ?? 0}</div>
            </div>
          </div>

          <div className="grid-2">
            <div className="card">
              <div className="card-header">
                <h3 className="card-title">Files by Language</h3>
                <span className="pill">{status.repository?.status}</span>
              </div>
              {langEntries.length === 0 ? (
                <p className="muted">No indexed files yet.</p>
              ) : (
                langEntries.map(([lang, count]) => (
                  <div className="bar-row" key={lang}>
                    <span className="bar-label">{lang}</span>
                    <div className="bar-track">
                      <div className="bar-fill" style={{ width: `${(count / maxLang) * 100}%` }} />
                    </div>
                    <span className="bar-count">{count}</span>
                  </div>
                ))
              )}
            </div>

            <div className="card">
              <div className="card-header">
                <h3 className="card-title">Structural Chunk Breakdown</h3>
                <span className="pill accent">AST Boundaries</span>
              </div>
              {chunkEntries.length === 0 ? (
                <p className="muted">No chunks indexed yet.</p>
              ) : (
                chunkEntries.map(([kind, count]) => (
                  <div className="bar-row" key={kind}>
                    <span className="bar-label">{kind}</span>
                    <div className="bar-track">
                      <div className="bar-fill" style={{ width: `${(count / maxChunk) * 100}%` }} />
                    </div>
                    <span className="bar-count">{count}</span>
                  </div>
                ))
              )}
            </div>
          </div>

          {activeReport && (
            <div className="card">
              <div className="card-header">
                <div>
                  <h3 className="card-title">Latest Sync / Indexing Run</h3>
                  <p className="card-subtitle">Run ID: {activeReport.runId} · Completed in {activeReport.durationMs} ms</p>
                </div>
                <span className={`pill ${activeReport.filesFailed > 0 ? 'amber' : 'emerald'}`}>
                  {activeReport.status}
                </span>
              </div>
              <div className="gap-8">
                <span className="pill">Scanned: {activeReport.filesScanned}</span>
                <span className="pill emerald">Indexed: {activeReport.filesIndexed}</span>
                <span className="pill cyan">Skipped Unchanged: {activeReport.filesSkippedUnchanged}</span>
                <span className="pill">Unsupported/Ignored: {activeReport.filesUnsupported}</span>
                <span className="pill">Deleted: {activeReport.filesDeleted}</span>
                <span className={`pill ${activeReport.filesFailed > 0 ? 'rose' : ''}`}>
                  Failed: {activeReport.filesFailed}
                </span>
              </div>

              {activeReport.failures?.length > 0 && (
                <div className="mt-12">
                  <div className="stat-label" style={{ color: '#fda4af', marginBottom: '6px' }}>File Failures</div>
                  {activeReport.failures.map((f, idx) => (
                    <div key={idx} className="alert error" style={{ marginBottom: '6px' }}>
                      <strong>{f.filePath}</strong>: {f.reason}
                    </div>
                  ))}
                </div>
              )}

              {activeReport.warnings?.length > 0 && (
                <div className="mt-12">
                  <div className="stat-label" style={{ color: '#fcd34d', marginBottom: '6px' }}>Parser Fallback Warnings</div>
                  {activeReport.warnings.map((w, idx) => (
                    <div key={idx} className="pill amber" style={{ display: 'block', borderRadius: '8px', marginBottom: '6px' }}>
                      {w}
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}
        </>
      )}
    </div>
  );
}
