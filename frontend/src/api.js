async function request(url, options = {}) {
  const res = await fetch(url, {
    headers: { 'Content-Type': 'application/json', ...(options.headers || {}) },
    ...options
  });
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = { message: text };
  }
  if (!res.ok) {
    throw new Error(data?.message || data?.error || `HTTP ${res.status}`);
  }
  return data;
}

export const api = {
  getAiInfo: () => request('/api/ai-info'),
  listRepositories: () => request('/api/repositories'),
  indexRepository: (payload) =>
    request('/api/repositories/index', { method: 'POST', body: JSON.stringify(payload) }),
  syncRepository: (repoId, forceReindex = false) =>
    request(`/api/repositories/${encodeURIComponent(repoId)}/sync?forceReindex=${forceReindex}`, { method: 'POST' }),
  getRepoStatus: (repoId) =>
    request(`/api/repositories/${encodeURIComponent(repoId)}/status`),
  searchCode: (payload) =>
    request('/api/search', { method: 'POST', body: JSON.stringify(payload) }),
  getChunkSource: (chunkId) =>
    request(`/api/chunks/${encodeURIComponent(chunkId)}`),
  exploreRelations: (repoId, target) => {
    const params = new URLSearchParams({ target });
    if (repoId) params.set('repoId', repoId);
    return request(`/api/relations?${params.toString()}`);
  },
  searchKnowledge: (repoId, query = '', category = '') => {
    const params = new URLSearchParams({ query, category, topK: '25' });
    if (repoId) params.set('repoId', repoId);
    return request(`/api/knowledge?${params.toString()}`);
  },
  saveKnowledge: (payload) =>
    request('/api/knowledge', { method: 'POST', body: JSON.stringify(payload) }),
  rateKnowledge: (noteId, payload) =>
    request(`/api/knowledge/${encodeURIComponent(noteId)}/rate`, { method: 'POST', body: JSON.stringify(payload) }),
  listMcpTools: () => request('/api/mcp/tools'),
  callMcpRpc: (rpcPayload) =>
    request('/mcp', { method: 'POST', body: JSON.stringify(rpcPayload) })
};
