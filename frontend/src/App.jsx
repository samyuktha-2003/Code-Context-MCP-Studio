import React, { useEffect, useState } from 'react';
import { api } from './api';
import RepositoriesTab from './components/RepositoriesTab';
import SearchTab from './components/SearchTab';
import DependenciesTab from './components/DependenciesTab';
import KnowledgeTab from './components/KnowledgeTab';
import McpPlaygroundTab from './components/McpPlaygroundTab';

const TABS = [
  { id: 'repos', label: 'Repositories & Status' },
  { id: 'search', label: 'Code Search & Source' },
  { id: 'deps', label: 'Dependency Explorer' },
  { id: 'knowledge', label: 'Knowledge Base' },
  { id: 'mcp', label: 'MCP Playground' }
];

export default function App() {
  const [activeTab, setActiveTab] = useState('repos');
  const [repositories, setRepositories] = useState([]);
  const [selectedRepoId, setSelectedRepoId] = useState('');
  const [status, setStatus] = useState(null);
  const [aiInfo, setAiInfo] = useState(null);
  const [depTarget, setDepTarget] = useState('');
  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');

  async function refreshAll(preferredRepoId = selectedRepoId) {
    try {
      const [repos, ai] = await Promise.all([api.listRepositories(), api.getAiInfo()]);
      setRepositories(repos || []);
      setAiInfo(ai);
      const nextId = preferredRepoId && repos.some((r) => r.repoId === preferredRepoId)
        ? preferredRepoId
        : repos[0]?.repoId || '';
      setSelectedRepoId(nextId);
      if (nextId) {
        const st = await api.getRepoStatus(nextId);
        setStatus(st);
      } else {
        setStatus(null);
      }
    } catch (err) {
      setError(err.message);
    }
  }

  useEffect(() => {
    refreshAll('');
  }, []);

  async function handleSelectRepo(repoId) {
    setSelectedRepoId(repoId);
    setError('');
    if (!repoId) {
      setStatus(null);
      return;
    }
    try {
      const st = await api.getRepoStatus(repoId);
      setStatus(st);
    } catch (err) {
      setError(err.message);
    }
  }

  function handleExploreTarget(target) {
    setDepTarget(target);
    setActiveTab('deps');
  }

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <div className="brand-icon">{'</>'}</div>
          <div>
            <div className="brand-title">Code Context MCP Studio</div>
            <div className="brand-sub">Spring Boot + React · Hybrid Semantic &amp; Lucene BM25 Knowledge Layer</div>
          </div>
        </div>

        <div className="topbar-meta">
          {aiInfo && (
            <span className="pill emerald">Model: {aiInfo.activeEmbeddingProvider}</span>
          )}
          <select
            className="repo-select"
            value={selectedRepoId}
            onChange={(e) => handleSelectRepo(e.target.value)}
          >
            {repositories.length === 0 ? (
              <option value="">No repositories indexed yet</option>
            ) : (
              repositories.map((r) => (
                <option key={r.repoId} value={r.repoId}>
                  {r.name} ({r.totalChunks} chunks)
                </option>
              ))
            )}
          </select>
        </div>
      </header>

      <nav className="nav-bar">
        {TABS.map((t) => (
          <button
            key={t.id}
            className={`nav-tab ${activeTab === t.id ? 'active' : ''}`}
            onClick={() => {
              setError('');
              setSuccess('');
              setActiveTab(t.id);
            }}
          >
            {t.label}
          </button>
        ))}
      </nav>

      <main className="main-content">
        {error && <div className="alert error">{error}</div>}
        {success && <div className="alert success">{success}</div>}

        {activeTab === 'repos' && (
          <RepositoriesTab
            selectedRepoId={selectedRepoId}
            status={status}
            aiInfo={aiInfo}
            onIndexed={(id) => refreshAll(id)}
            onError={setError}
            onSuccess={setSuccess}
          />
        )}

        {activeTab === 'search' && (
          <SearchTab
            selectedRepoId={selectedRepoId}
            onExploreTarget={handleExploreTarget}
            onError={setError}
          />
        )}

        {activeTab === 'deps' && (
          <DependenciesTab
            selectedRepoId={selectedRepoId}
            initialTarget={depTarget}
            onError={setError}
          />
        )}

        {activeTab === 'knowledge' && (
          <KnowledgeTab
            selectedRepoId={selectedRepoId}
            onError={setError}
            onSuccess={setSuccess}
          />
        )}

        {activeTab === 'mcp' && (
          <McpPlaygroundTab
            selectedRepoId={selectedRepoId}
            onError={setError}
          />
        )}
      </main>
    </div>
  );
}
