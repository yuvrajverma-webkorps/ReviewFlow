import React, { useEffect, useState } from 'react';
import { ExternalLink, Github, RefreshCw, ShieldCheck, Unplug } from 'lucide-react';

type ApiClient = {
  get: (url: string, config?: any) => Promise<{ data: any }>;
  post: (url: string, body?: any) => Promise<{ data: any }>;
  put: (url: string, body?: any) => Promise<{ data: any }>;
  delete: (url: string) => Promise<{ data: any }>;
};
type User = { id: number; role: string; teamId?: number };

function message(error: any, fallback: string) {
  return error?.response?.data?.detail || error?.response?.data?.message || fallback;
}

export function GitHubIntegrationsPage({ api, user }: { api: ApiClient; user: User }) {
  const [connections, setConnections] = useState<any[]>([]);
  const [teams, setTeams] = useState<any[]>([]);
  const [teamId, setTeamId] = useState(user.teamId ? String(user.teamId) : '');
  const [token, setToken] = useState('');
  const [connectionId, setConnectionId] = useState<number | null>(null);
  const [repositories, setRepositories] = useState<any[]>([]);
  const [loading, setLoading] = useState(false);
  const [note, setNote] = useState('');
  const [error, setError] = useState('');

  async function refreshConnections() {
    const { data } = await api.get('/integrations/github/connections');
    setConnections(data || []);
    if (connectionId && !data.some((c: any) => c.id === connectionId)) setConnectionId(null);
  }
  async function loadRepositories(id: number) {
    setConnectionId(id);
    setLoading(true);
    setError('');
    try {
      setRepositories(
        (await api.get(`/integrations/github/connections/${id}/repositories`)).data || [],
      );
    } catch (e) {
      setError(message(e, 'Could not load repositories. Check the token and repository access.'));
    } finally {
      setLoading(false);
    }
  }
  useEffect(() => {
    refreshConnections().catch((e) => setError(message(e, 'Could not load GitHub connections.')));
    if (user.role === 'ADMIN')
      api
        .get('/teams')
        .then((r) => setTeams(r.data || []))
        .catch(() => setTeams([]));
    // connection list is loaded on entry; refreshing is explicit after mutations.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  async function connect(e: React.FormEvent) {
    e.preventDefault();
    setError('');
    setNote('');
    setLoading(true);
    try {
      const { data } = await api.post('/integrations/github/connections', {
        token,
        teamId: Number(teamId),
      });
      setToken('');
      setNote(`Connected GitHub account ${data.accountLogin}.`);
      await refreshConnections();
      await loadRepositories(data.id);
    } catch (e) {
      setError(message(e, 'Could not connect to GitHub. Verify the token and try again.'));
    } finally {
      setLoading(false);
    }
  }
  function toggleRepository(id: number) {
    setRepositories((rows) => rows.map((r) => (r.id === id ? { ...r, selected: !r.selected } : r)));
  }
  async function saveRepositories() {
    if (!connectionId) return;
    setError('');
    setNote('');
    setLoading(true);
    try {
      const selected = repositories.filter((r) => r.selected).map((r) => r.id);
      await api.put(`/integrations/github/connections/${connectionId}/repositories`, {
        repositoryIds: selected,
      });
      setNote(`${selected.length} repositories selected for ReviewFlow.`);
      await refreshConnections();
      await loadRepositories(connectionId);
    } catch (e) {
      setError(message(e, 'Could not save repository selection.'));
    } finally {
      setLoading(false);
    }
  }
  async function sync() {
    if (!connectionId) return;
    setError('');
    setNote('Syncing pull requests…');
    setLoading(true);
    try {
      const { data } = await api.post(`/integrations/github/connections/${connectionId}/sync`);
      setNote(
        `Sync ${data.status.toLowerCase()}: ${data.imported} new pull requests, ${data.updated} refreshed, across ${data.repositories} repositories.`,
      );
      if (data.errors?.length) setError(data.errors.join(' · '));
      await refreshConnections();
      await loadRepositories(connectionId);
    } catch (e) {
      setNote('');
      setError(message(e, 'Sync failed. Check the connection and selected repositories.'));
    } finally {
      setLoading(false);
    }
  }
  async function disconnect(id: number) {
    if (
      !window.confirm(
        'Disconnect this GitHub account? Its saved token will be erased. Imported pull request history will remain in ReviewFlow.',
      )
    )
      return;
    setError('');
    setNote('');
    setLoading(true);
    try {
      await api.delete(`/integrations/github/connections/${id}`);
      setNote('GitHub account disconnected. Imported pull request history was retained.');
      if (connectionId === id) {
        setConnectionId(null);
        setRepositories([]);
      }
      await refreshConnections();
    } catch (e) {
      setError(message(e, 'Could not disconnect GitHub.'));
    } finally {
      setLoading(false);
    }
  }

  return (
    <>
      <div className="heading">
        <div>
          <small>REVIEWFLOW WORKSPACE</small>
          <h1>GitHub repositories</h1>
          <p>Connect repositories and bring their pull requests into the team review queue.</p>
        </div>
      </div>
      {note && (
        <p className="notice" role="status">
          {note}
        </p>
      )}
      {error && (
        <p className="error" role="alert">
          {error}
        </p>
      )}
      <div className="integration-grid">
        <form className="panel form integration-connect" onSubmit={connect}>
          <h2>
            <Github size={18} /> Connect GitHub
          </h2>
          <p className="muted">
            Use a fine-grained personal access token with read-only Metadata and Pull requests
            access for the repositories you want to show.
          </p>
          {user.role === 'ADMIN' && (
            <label>
              ReviewFlow team
              <select required value={teamId} onChange={(e) => setTeamId(e.target.value)}>
                <option value="">Choose a team</option>
                {teams.map((t) => (
                  <option key={t.id} value={t.id}>
                    {t.name}
                  </option>
                ))}
              </select>
            </label>
          )}
          <label>
            GitHub personal access token
            <input
              type="password"
              autoComplete="new-password"
              value={token}
              onChange={(e) => setToken(e.target.value)}
              required
              maxLength={500}
              placeholder="ghp_… or github_pat_…"
            />
          </label>
          <button className="primary" disabled={loading || !teamId}>
            <ShieldCheck size={15} /> Verify and connect
          </button>
          <small className="muted">
            The token is encrypted before storage and never shown again. It is only used by the
            backend to read repositories and pull requests.
          </small>
        </form>
        <div className="panel">
          <h2>Connected accounts</h2>
          {!connections.length ? (
            <p className="muted">No GitHub accounts are connected yet.</p>
          ) : (
            <div className="connection-list">
              {connections.map((c) => (
                <div className="connection-row" key={c.id}>
                  <div>
                    <b>
                      <Github size={14} /> {c.account_login}
                    </b>
                    <small>
                      {c.teamName} · {c.selectedRepositories} repositories · {c.lastSyncStatus}
                      {c.lastSyncedAt
                        ? ` · Last sync ${new Date(c.lastSyncedAt).toLocaleString()}`
                        : ''}
                    </small>
                    {c.lastSyncError && <small className="error">{c.lastSyncError}</small>}
                  </div>
                  <button onClick={() => loadRepositories(c.id)} disabled={loading}>
                    Manage
                  </button>
                  <button
                    onClick={() => disconnect(c.id)}
                    disabled={loading}
                    aria-label={`Disconnect ${c.account_login}`}
                  >
                    <Unplug size={15} />
                  </button>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
      {connectionId && (
        <div className="panel repo-picker">
          <div className="section-head">
            <div>
              <h2>Choose repositories</h2>
              <p className="muted">
                Selected repositories sync automatically every five minutes. Use Sync now for an
                immediate refresh.
              </p>
            </div>
            <div className="actions">
              <button onClick={sync} disabled={loading}>
                <RefreshCw size={14} /> Sync now
              </button>
              <button className="primary" onClick={saveRepositories} disabled={loading}>
                Save selection
              </button>
            </div>
          </div>
          {loading && !repositories.length ? (
            <p>Loading repositories…</p>
          ) : repositories.length ? (
            repositories.map((r) => (
              <label className="repo-option" key={r.id}>
                <input
                  type="checkbox"
                  checked={!!r.selected}
                  onChange={() => toggleRepository(r.id)}
                />
                <span>
                  <b>{r.fullName}</b>
                  <small>
                    {r.isPrivate ? 'Private' : 'Public'} · default branch {r.defaultBranch} ·{' '}
                    {r.lastSyncStatus}
                  </small>
                </span>
                <a
                  href={r.htmlUrl}
                  target="_blank"
                  rel="noreferrer"
                  aria-label={`Open ${r.fullName} on GitHub`}
                >
                  <ExternalLink size={14} />
                </a>
              </label>
            ))
          ) : (
            <p className="muted">
              No repositories found. The token needs access to at least one GitHub repository.
            </p>
          )}
        </div>
      )}
    </>
  );
}

export function RepositoryHealth({ api }: { api: ApiClient }) {
  const [repos, setRepos] = useState<any[]>([]);
  const [error, setError] = useState('');
  useEffect(() => {
    api
      .get('/integrations/github/repository-health')
      .then((r) => setRepos(r.data || []))
      .catch((e) => setError(message(e, 'Repository health is unavailable.')));
  }, [api]);
  return (
    <div className="panel wide">
      <h2>Repository review hotspots</h2>
      <p className="muted">
        Live GitHub queues ranked by overdue work and the age of their oldest open pull request.
      </p>
      {error ? (
        <p className="muted">
          Connect and select a GitHub repository to see cross-repository health.
        </p>
      ) : !repos.length ? (
        <p className="muted">
          Connect and select a GitHub repository to see cross-repository health.
        </p>
      ) : (
        <div className="repo-health-grid">
          {repos.map((r) => {
            const attention =
              Number(r.overdue) > 0
                ? 'Overdue'
                : Number(r.oldestOpenHours) >= 48
                  ? 'Aging'
                  : 'On track';
            const tone =
              attention === 'Overdue' ? 'danger' : attention === 'Aging' ? 'warning' : 'good';
            return (
              <article className={`repo-health ${tone}`} key={r.id}>
                <div className="repo-health-title">
                  <div>
                    <b>{r.repository}</b>
                    <small>Connected as {r.connectedAccount}</small>
                  </div>
                  <span className={`signal ${tone}`}>{attention}</span>
                </div>
                <div className="repo-health-metrics">
                  <span>
                    <b>{r.openPullRequests}</b> open
                  </span>
                  <span>
                    <b>{r.waitingForReview}</b> waiting
                  </span>
                  <span>
                    <b>{r.overdue}</b> overdue
                  </span>
                  <span>
                    <b>{r.critical}</b> critical
                  </span>
                </div>
                <small>
                  Oldest open PR: {Number(r.oldestOpenHours) ? `${r.oldestOpenHours}h` : '—'}
                </small>
              </article>
            );
          })}
        </div>
      )}
    </div>
  );
}
