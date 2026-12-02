import React, { useEffect, useState } from 'react';
import { api } from '../api';

export default function KnowledgeTab({ selectedRepoId, onError, onSuccess }) {
  const [query, setQuery] = useState('');
  const [notes, setNotes] = useState([]);
  const [title, setTitle] = useState('');
  const [category, setCategory] = useState('architecture');
  const [content, setContent] = useState('');
  const [tags, setTags] = useState('');
  const [relatedFiles, setRelatedFiles] = useState('');
  const [relatedSymbols, setRelatedSymbols] = useState('');
  const [refinements, setRefinements] = useState({});
  const [saving, setSaving] = useState(false);

  async function loadNotes(q = query) {
    if (!selectedRepoId) {
      setNotes([]);
      return;
    }
    try {
      const data = await api.searchKnowledge(selectedRepoId, q);
      setNotes(data || []);
    } catch (err) {
      onError(err.message);
    }
  }

  useEffect(() => {
    loadNotes('');
  }, [selectedRepoId]);

  async function handleSave(e) {
    e.preventDefault();
    if (!selectedRepoId) {
      onError('Index or select a repository first.');
      return;
    }
    setSaving(true);
    onError('');
    try {
      await api.saveKnowledge({
        repoId: selectedRepoId,
        title: title.trim(),
        category: category.trim(),
        content: content.trim(),
        tags: tags.split(',').map((s) => s.trim()).filter(Boolean),
        relatedFiles: relatedFiles.split(',').map((s) => s.trim()).filter(Boolean),
        relatedSymbols: relatedSymbols.split(',').map((s) => s.trim()).filter(Boolean)
      });
      setTitle('');
      setContent('');
      setTags('');
      setRelatedFiles('');
      setRelatedSymbols('');
      onSuccess('Knowledge note saved to reusable memory.');
      await loadNotes(query);
    } catch (err) {
      onError(err.message);
    } finally {
      setSaving(false);
    }
  }

  async function handleRate(noteId, helpful) {
    try {
      const refined = refinements[noteId] || '';
      await api.rateKnowledge(noteId, { helpful, refinedInsight: refined });
      setRefinements((prev) => ({ ...prev, [noteId]: '' }));
      onSuccess(helpful ? 'Marked helpful — confidence boosted!' : 'Feedback recorded — confidence adjusted.');
      await loadNotes(query);
    } catch (err) {
      onError(err.message);
    }
  }

  return (
    <div className="split-pane">
      <div className="card">
        <div className="card-header">
          <div>
            <h3 className="card-title">Reusable Codebase Knowledge</h3>
            <p className="card-subtitle">
              Notes saved here persist across AI sessions and rank higher as they prove helpful.
            </p>
          </div>
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            loadNotes(query);
          }}
          className="form-row mb-12"
        >
          <div className="field">
            <input
              className="input"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="Search stored notes by topic, file, or symbol..."
            />
          </div>
          <button className="btn" type="submit">Search Notes</button>
        </form>

        {notes.length === 0 ? (
          <p className="muted">No knowledge notes stored for this repository yet.</p>
        ) : (
          <div className="result-list">
            {notes.map(({ note, relevanceScore }) => (
              <div key={note.id} className="stat-card">
                <div className="result-top">
                  <div>
                    <div className="symbol-name" style={{ fontSize: '14px' }}>{note.title}</div>
                    <div className="gap-8 mt-12">
                      <span className="pill accent">{note.category}</span>
                      <span className="pill emerald">Confidence {note.confidenceScore}</span>
                      <span className="pill cyan">Used {note.usageCount}x</span>
                      <span className="pill">Votes {note.helpfulVotes >= 0 ? `+${note.helpfulVotes}` : note.helpfulVotes}</span>
                      {query && <span className="pill amber">Match {relevanceScore.toFixed(3)}</span>}
                    </div>
                  </div>
                </div>

                <p style={{ fontSize: '13px', lineHeight: 1.55, color: '#dbeafe', whiteSpace: 'pre-wrap', marginTop: '10px' }}>
                  {note.content}
                </p>

                <div className="gap-8 mt-12">
                  {note.tags?.map((t, i) => <span className="pill" key={i}>#{t}</span>)}
                  {note.relatedFiles?.map((f, i) => <span className="pill cyan" key={i}>{f}</span>)}
                  {note.relatedSymbols?.map((s, i) => <span className="pill accent" key={i}>{s}</span>)}
                </div>

                <div className="form-row mt-12">
                  <input
                    className="input"
                    style={{ flex: 2 }}
                    placeholder="Optional refinement or correction..."
                    value={refinements[note.id] || ''}
                    onChange={(e) => setRefinements((p) => ({ ...p, [note.id]: e.target.value }))}
                  />
                  <button className="btn btn-sm" onClick={() => handleRate(note.id, true)}>
                    Helpful (+0.15)
                  </button>
                  <button className="btn btn-sm" onClick={() => handleRate(note.id, false)}>
                    Outdated (-0.20)
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      <div className="card">
        <div className="card-header">
          <div>
            <h3 className="card-title">Add Reusable Knowledge Note</h3>
            <p className="card-subtitle">Capture architecture decisions, conventions, or debugging insights.</p>
          </div>
        </div>
        <form onSubmit={handleSave} style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
          <div className="field">
            <label>Title</label>
            <input className="input" value={title} onChange={(e) => setTitle(e.target.value)} placeholder="e.g. Hybrid Search Ranking Formula" required />
          </div>
          <div className="field">
            <label>Category</label>
            <select className="select" value={category} onChange={(e) => setCategory(e.target.value)}>
              <option value="architecture">architecture</option>
              <option value="auth">auth</option>
              <option value="database">database</option>
              <option value="convention">convention</option>
              <option value="bugfix">bugfix</option>
              <option value="performance">performance</option>
            </select>
          </div>
          <div className="field">
            <label>Detailed Context / Note</label>
            <textarea className="textarea" value={content} onChange={(e) => setContent(e.target.value)} placeholder="Explain how components interact, invariants, or pitfalls..." required />
          </div>
          <div className="field">
            <label>Tags (comma-separated)</label>
            <input className="input" value={tags} onChange={(e) => setTags(e.target.value)} placeholder="search, rrf, lucene" />
          </div>
          <div className="field">
            <label>Related Files (comma-separated)</label>
            <input className="input" value={relatedFiles} onChange={(e) => setRelatedFiles(e.target.value)} placeholder="src/main/java/.../SearchService.java" />
          </div>
          <div className="field">
            <label>Related Symbols (comma-separated)</label>
            <input className="input" value={relatedSymbols} onChange={(e) => setRelatedSymbols(e.target.value)} placeholder="SearchService, LuceneKeywordIndex" />
          </div>
          <button className="btn btn-primary" type="submit" disabled={saving}>
            {saving ? 'Saving...' : 'Save Knowledge Note'}
          </button>
        </form>
      </div>
    </div>
  );
}
