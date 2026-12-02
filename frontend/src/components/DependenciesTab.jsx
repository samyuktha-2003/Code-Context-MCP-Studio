import React, { useEffect, useState } from 'react';
import { api } from '../api';

export default function DependenciesTab({ selectedRepoId, initialTarget, onError }) {
  const [target, setTarget] = useState(initialTarget || '');
  const [graph, setGraph] = useState(null);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    if (initialTarget) {
      setTarget(initialTarget);
      loadGraph(initialTarget);
    }
  }, [initialTarget]);

  async function loadGraph(sym) {
    if (!sym || !sym.trim()) return;
    setLoading(true);
    onError('');
    try {
      const data = await api.exploreRelations(selectedRepoId, sym.trim());
      setGraph(data);
    } catch (err) {
      onError(err.message);
    } finally {
      setLoading(false);
    }
  }

  function handleSubmit(e) {
    e.preventDefault();
    loadGraph(target);
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '18px' }}>
      <div className="card">
        <form onSubmit={handleSubmit} className="form-row">
          <div className="field" style={{ flex: 3 }}>
            <label>Symbol Name or Chunk ID</label>
            <input
              className="input"
              value={target}
              onChange={(e) => setTarget(e.target.value)}
              placeholder="e.g. IndexingService, SearchService, or a chunkId"
              required
            />
          </div>
          <button className="btn btn-primary" type="submit" disabled={loading}>
            {loading ? 'Exploring...' : 'Explore Relationships'}
          </button>
        </form>
      </div>

      {graph && (
        <>
          <div className="card">
            <div className="card-header">
              <div>
                <h3 className="card-title">{graph.focusChunk.qualifiedName}</h3>
                <p className="card-subtitle">
                  {graph.focusChunk.filePath} · L{graph.focusChunk.startLine}–L{graph.focusChunk.endLine}
                </p>
              </div>
              <div className="gap-8">
                <span className="pill accent">{graph.focusChunk.chunkType}</span>
                <span className="pill">{graph.focusChunk.language}</span>
              </div>
            </div>
            {graph.focusChunk.signature && (
              <pre className="code-block">{graph.focusChunk.signature}</pre>
            )}
          </div>

          <div className="grid-2">
            <div className="card">
              <div className="card-header">
                <h3 className="card-title">Outgoing Dependencies ({graph.outgoingRelations.length})</h3>
                <span className="pill cyan">Calls / Imports / Types / Inherits</span>
              </div>
              {graph.outgoingRelations.length === 0 ? (
                <p className="muted">No outgoing relations extracted for this chunk.</p>
              ) : (
                <div className="result-list">
                  {graph.outgoingRelations.map((r, i) => (
                    <div
                      key={i}
                      className="stat-card"
                      style={{ cursor: r.resolvedTargetChunkId ? 'pointer' : 'default' }}
                      onClick={() => r.resolvedTargetChunkId && loadGraph(r.resolvedTargetChunkId)}
                    >
                      <div className="gap-8">
                        <span className="pill accent">{r.relationType}</span>
                        <span className="symbol-name" style={{ fontSize: '13px' }}>{r.targetSymbol}</span>
                        <span className="muted">L{r.lineNumber}</span>
                        {r.resolvedTargetChunkId && <span className="pill emerald">Indexed · Click to inspect</span>}
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div className="card">
              <div className="card-header">
                <h3 className="card-title">Incoming References ({graph.incomingRelations.length})</h3>
                <span className="pill emerald">Callers / Subtypes / Consumers</span>
              </div>
              {graph.incomingRelations.length === 0 ? (
                <p className="muted">No incoming references found inside this repository.</p>
              ) : (
                <div className="result-list">
                  {graph.incomingRelations.map((r, i) => (
                    <div
                      key={i}
                      className="stat-card"
                      style={{ cursor: 'pointer' }}
                      onClick={() => loadGraph(r.sourceSymbol)}
                    >
                      <div className="gap-8">
                        <span className="pill emerald">{r.relationType}</span>
                        <span className="symbol-name" style={{ fontSize: '13px' }}>{r.sourceSymbol}</span>
                      </div>
                      <div className="file-loc">{r.sourceFilePath} · L{r.lineNumber}</div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </div>

          {graph.siblingChunksInSameFile?.length > 0 && (
            <div className="card">
              <div className="card-header">
                <h3 className="card-title">Sibling Elements in Same File</h3>
              </div>
              <div className="gap-8">
                {graph.siblingChunksInSameFile.map((s) => (
                  <button
                    key={s.chunkId}
                    className="btn btn-sm"
                    onClick={() => loadGraph(s.chunkId)}
                  >
                    {s.chunkType}: {s.symbolName} (L{s.startLine})
                  </button>
                ))}
              </div>
            </div>
          )}
        </>
      )}
    </div>
  );
}
