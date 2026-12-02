import React, { useState } from 'react';
import { api } from '../api';

export default function SearchTab({ selectedRepoId, onExploreTarget, onError }) {
  const [query, setQuery] = useState('');
  const [mode, setMode] = useState('HYBRID');
  const [language, setLanguage] = useState('');
  const [chunkType, setChunkType] = useState('');
  const [topK, setTopK] = useState(10);
  const [results, setResults] = useState([]);
  const [meta, setMeta] = useState(null);
  const [selectedChunk, setSelectedChunk] = useState(null);
  const [searching, setSearching] = useState(false);

  async function handleSearch(e) {
    e.preventDefault();
    if (!query.trim()) return;
    setSearching(true);
    onError('');
    try {
      const res = await api.searchCode({
        repoId: selectedRepoId || null,
        query: query.trim(),
        mode,
        language: language.trim() || null,
        chunkType: chunkType.trim() || null,
        topK: Number(topK) || 10
      });
      setResults(res.results || []);
      setMeta(res);
      if (res.results?.length > 0) {
        await inspectChunk(res.results[0].chunkId);
      } else {
        setSelectedChunk(null);
      }
    } catch (err) {
      onError(err.message);
    } finally {
      setSearching(false);
    }
  }

  async function inspectChunk(chunkId) {
    try {
      const full = await api.getChunkSource(chunkId);
      setSelectedChunk(full);
    } catch (err) {
      onError(err.message);
    }
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '18px' }}>
      <div className="card">
        <form onSubmit={handleSearch} className="form-row">
          <div className="field" style={{ flex: 3, minWidth: '250px' }}>
            <label>Natural-Language or Keyword Code Query</label>
            <input
              className="input"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="e.g. how does hybrid search rank results? or JavaAstCodeParser"
              required
            />
          </div>
          <div className="field" style={{ maxWidth: '150px' }}>
            <label>Search Mode</label>
            <select className="select" value={mode} onChange={(e) => setMode(e.target.value)}>
              <option value="HYBRID">HYBRID (RRF)</option>
              <option value="SEMANTIC">SEMANTIC</option>
              <option value="KEYWORD">KEYWORD (BM25)</option>
            </select>
          </div>
          <div className="field" style={{ maxWidth: '140px' }}>
            <label>Language</label>
            <select className="select" value={language} onChange={(e) => setLanguage(e.target.value)}>
              <option value="">All</option>
              <option value="java">Java</option>
              <option value="python">Python</option>
              <option value="typescript">TypeScript</option>
              <option value="javascript">JavaScript</option>
              <option value="go">Go</option>
              <option value="sql">SQL</option>
              <option value="markdown">Markdown</option>
            </select>
          </div>
          <div className="field" style={{ maxWidth: '140px' }}>
            <label>Chunk Type</label>
            <select className="select" value={chunkType} onChange={(e) => setChunkType(e.target.value)}>
              <option value="">All</option>
              <option value="CLASS">CLASS</option>
              <option value="INTERFACE">INTERFACE</option>
              <option value="RECORD">RECORD</option>
              <option value="METHOD">METHOD</option>
              <option value="FUNCTION">FUNCTION</option>
              <option value="CONSTRUCTOR">CONSTRUCTOR</option>
            </select>
          </div>
          <div className="field" style={{ maxWidth: '90px', minWidth: '80px' }}>
            <label>Top K</label>
            <input
              className="input"
              type="number"
              min="1"
              max="50"
              value={topK}
              onChange={(e) => setTopK(e.target.value)}
            />
          </div>
          <button className="btn btn-primary" type="submit" disabled={searching}>
            {searching ? 'Searching...' : 'Search Code'}
          </button>
        </form>
        {meta && (
          <div className="gap-8 mt-12">
            <span className="pill accent">Mode: {meta.mode}</span>
            <span className="pill emerald">Results: {meta.resultCount}</span>
            <span className="pill">Embedding: {meta.embeddingProvider}</span>
          </div>
        )}
      </div>

      <div className="split-pane">
        <div className="card">
          <div className="card-header">
            <h3 className="card-title">Ranked Search Results</h3>
            <span className="muted">{results.length} matches</span>
          </div>
          {results.length === 0 ? (
            <p className="muted">Enter a natural-language question or identifier to search the indexed repository.</p>
          ) : (
            <div className="result-list">
              {results.map((r) => (
                <div
                  key={r.chunkId}
                  className={`result-item ${selectedChunk?.id === r.chunkId ? 'selected' : ''}`}
                  onClick={() => inspectChunk(r.chunkId)}
                >
                  <div className="result-top">
                    <div>
                      <div className="symbol-name">{r.qualifiedName || r.symbolName}</div>
                      <div className="file-loc">
                        {r.filePath} · L{r.startLine}–L{r.endLine}
                      </div>
                    </div>
                    <div className="gap-8">
                      <span className="pill accent">{r.chunkType}</span>
                      <span className="pill">{r.language}</span>
                      <span className="pill emerald">Score {r.combinedScore.toFixed(3)}</span>
                    </div>
                  </div>
                  {r.signature && (
                    <div className="muted mt-12" style={{ fontFamily: 'var(--font-mono)', fontSize: '12px' }}>
                      {r.signature}
                    </div>
                  )}
                  <div className="gap-8 mt-12">
                    <span className="pill cyan">Semantic {r.semanticScore.toFixed(3)}</span>
                    <span className="pill amber">Keyword {r.keywordScore.toFixed(3)}</span>
                    {r.annotations?.map((a, i) => (
                      <span className="pill" key={i}>{a}</span>
                    ))}
                  </div>
                  {r.sourcePreview && <pre className="code-block">{r.sourcePreview}</pre>}
                </div>
              ))}
            </div>
          )}
        </div>

        <div className="card" style={{ position: 'sticky', top: '84px' }}>
          <div className="card-header">
            <div>
              <h3 className="card-title">
                {selectedChunk ? selectedChunk.symbolName : 'Complete Source Inspector'}
              </h3>
              <p className="card-subtitle">
                {selectedChunk
                  ? `${selectedChunk.filePath} (Lines ${selectedChunk.startLine}–${selectedChunk.endLine})`
                  : 'Select a search result to inspect full source code & metadata'}
              </p>
            </div>
            {selectedChunk && (
              <button
                className="btn btn-sm"
                onClick={() => onExploreTarget(selectedChunk.id)}
              >
                Explore Dependencies
              </button>
            )}
          </div>

          {selectedChunk ? (
            <>
              <div className="gap-8 mb-12">
                <span className="pill accent">{selectedChunk.chunkType}</span>
                <span className="pill">{selectedChunk.language}</span>
                {selectedChunk.parentSymbol && (
                  <span className="pill cyan">Parent: {selectedChunk.parentSymbol}</span>
                )}
                {Object.entries(selectedChunk.metadata || {}).map(([k, v]) => (
                  <span className="pill" key={k}>{k}: {v}</span>
                ))}
              </div>
              {selectedChunk.docstring && (
                <div className="alert success" style={{ marginBottom: '12px', fontSize: '12px' }}>
                  {selectedChunk.docstring}
                </div>
              )}
              <div className="code-lines">
                {selectedChunk.sourceCode.split(/\r?\n/).map((line, idx) => (
                  <div className="code-line" key={idx}>
                    <span className="line-num">{selectedChunk.startLine + idx}</span>
                    <span className="line-text">{line}</span>
                  </div>
                ))}
              </div>
            </>
          ) : (
            <p className="muted">No chunk selected yet.</p>
          )}
        </div>
      </div>
    </div>
  );
}
