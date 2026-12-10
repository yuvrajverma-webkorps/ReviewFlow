import React, { useState } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Link, Navigate, Route, Routes, useParams } from 'react-router-dom';
import axios from 'axios';
import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query';
import {
  Activity,
  AlertTriangle,
  BarChart3,
  Bell,
  CheckCheck,
  ClipboardList,
  Clock3,
  Code2,
  GitPullRequest,
  Github,
  LayoutDashboard,
  LogOut,
  Plus,
  Users,
} from 'lucide-react';
import {
  Bar,
  BarChart as BC,
  CartesianGrid,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
  PieChart,
  Pie,
  Cell,
} from 'recharts';
import './style.css';
import { GitHubIntegrationsPage, RepositoryHealth } from './GitHubIntegrations';
const api = axios.create({
  baseURL: '/api/v1',
  withCredentials: true,
  xsrfCookieName: 'XSRF-TOKEN',
  xsrfHeaderName: 'X-XSRF-TOKEN',
  withXSRFToken: true,
});
let refreshRequest: Promise<unknown> | null = null;
api.interceptors.response.use(
  (r) => r,
  async (error) => {
    const c = error.config as any;
    if (
      error.response?.status === 401 &&
      c &&
      !c._reviewFlowRetried &&
      !/^\/auth\/(login|refresh|logout|csrf|forgot-password|reset-password)$/.test(
        String(c.url || ''),
      )
    ) {
      c._reviewFlowRetried = true;
      try {
        refreshRequest ??= api.post('/auth/refresh').finally(() => {
          refreshRequest = null;
        });
        await refreshRequest;
        return api(c);
      } catch {
        window.dispatchEvent(new Event('reviewflow:session-expired'));
      }
    }
    return Promise.reject(error);
  },
);
const qc = new QueryClient();
type U = {
  id: number;
  name: string;
  email: string;
  role: string;
  permissions?: string[];
  teamId?: number;
};
function App() {
  const [u, su] = useState<U | null>(null),
    [ready, sReady] = useState(false);
  React.useEffect(() => {
    const expired = () => su(null);
    window.addEventListener('reviewflow:session-expired', expired);
    api
      .get('/auth/me')
      .then((r) => su(r.data))
      .catch(() => su(null))
      .finally(() => sReady(true));
    return () => window.removeEventListener('reviewflow:session-expired', expired);
  }, []);
  async function logout() {
    try {
      await api.post('/auth/logout');
    } finally {
      su(null);
    }
  }
  if (!ready) return <div className="login">Loading secure workspace…</div>;
  return (
    <QueryClientProvider client={qc}>
      <BrowserRouter>{u ? <Shell u={u} out={logout} /> : <Login done={su} />}</BrowserRouter>
    </QueryClientProvider>
  );
}
function Login({ done }: { done: (x: U) => void }) {
  const [email, se] = useState('lead@reviewflow.local'),
    [pw, sp] = useState('ReviewFlow!2026'),
    [err, sErr] = useState(''),
    [mode, setMode] = useState<'login' | 'forgot' | 'reset'>('login'),
    [token, setToken] = useState(''),
    [notice, setNotice] = useState('');
  React.useEffect(() => {
    api.get('/auth/csrf').catch(() => {});
  }, []);
  async function go(e: React.FormEvent) {
    e.preventDefault();
    sErr('');
    try {
      const { data } = await api.post('/auth/login', { email, password: pw });
      done(data.user);
    } catch {
      sErr('Sign in failed. Check credentials and API availability.');
    }
  }
  async function forgot(e: React.FormEvent) {
    e.preventDefault();
    sErr('');
    try {
      const { data } = await api.post('/auth/forgot-password', { email });
      setNotice(data.message || 'If the account exists, reset instructions will be sent.');
      if (data.developmentOnlyResetToken) {
        setToken(data.developmentOnlyResetToken);
        setMode('reset');
      }
    } catch {
      sErr('Unable to request a password reset right now.');
    }
  }
  async function reset(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    sErr('');
    const f = new FormData(e.currentTarget);
    try {
      await api.post('/auth/reset-password', { token, password: f.get('password') });
      setNotice('Password updated. Sign in with your new password.');
      setMode('login');
      sp('');
    } catch (e: any) {
      sErr(e.response?.data?.detail || 'Reset token is invalid or expired.');
    }
  }
  return (
    <div className="login">
      <div className="logo">
        <Code2 /> ReviewFlow
      </div>
      {mode === 'login' ? (
        <form className="box" onSubmit={go}>
          <small>ENGINEERING OPERATIONS</small>
          <h1>Welcome back</h1>
          <p>Sign in to your review workspace.</p>
          {notice && <p role="status">{notice}</p>}
          {err && (
            <p className="error" role="alert">
              {err}
            </p>
          )}
          <label>
            Email
            <input
              type="email"
              value={email}
              onChange={(e) => se(e.target.value)}
              required
              autoComplete="username"
            />
          </label>
          <label>
            Password
            <input
              type="password"
              value={pw}
              onChange={(e) => sp(e.target.value)}
              required
              autoComplete="current-password"
            />
          </label>
          <button className="primary">Sign in</button>
          <button
            type="button"
            onClick={() => {
              setMode('forgot');
              setNotice('');
              sErr('');
            }}
          >
            Forgot password?
          </button>
          <p className="hint">Demo: lead@reviewflow.local · ReviewFlow!2026</p>
        </form>
      ) : mode === 'forgot' ? (
        <form className="box" onSubmit={forgot}>
          <small>ACCOUNT RECOVERY</small>
          <h1>Reset password</h1>
          <p>
            If email delivery is configured, instructions will be sent. Contact an administrator for
            a local reset.
          </p>
          {err && (
            <p className="error" role="alert">
              {err}
            </p>
          )}
          <label>
            Email
            <input
              type="email"
              value={email}
              onChange={(e) => se(e.target.value)}
              required
              autoComplete="email"
            />
          </label>
          <button className="primary">Request reset</button>
          <button type="button" onClick={() => setMode('login')}>
            Back to sign in
          </button>
        </form>
      ) : (
        <form className="box" onSubmit={reset}>
          <small>ACCOUNT RECOVERY</small>
          <h1>Choose a new password</h1>
          {notice && <p role="status">{notice}</p>}
          {err && (
            <p className="error" role="alert">
              {err}
            </p>
          )}
          <label>
            Reset token
            <input
              value={token}
              onChange={(e) => setToken(e.target.value)}
              required
              autoComplete="one-time-code"
            />
          </label>
          <label>
            New password
            <input
              name="password"
              type="password"
              minLength={12}
              maxLength={100}
              required
              autoComplete="new-password"
            />
          </label>
          <button className="primary">Update password</button>
          <button type="button" onClick={() => setMode('login')}>
            Back to sign in
          </button>
        </form>
      )}
    </div>
  );
}
const nav = [
  ['Overview', '/', LayoutDashboard],
  ['Pull requests', '/pull-requests', GitPullRequest],
  ['Assignments', '/assignments', CheckCheck],
  ['Workload', '/workload', Activity],
  ['Developers', '/developers', Users],
  ['SLA', '/sla', Clock3],
  ['Stale reviews', '/stale', AlertTriangle],
  ['Notifications', '/notifications', Bell],
  ['History', '/history', CheckCheck],
  ['Analytics', '/analytics', BarChart3],
  ['GitHub repositories', '/integrations/github', Github],
] as const;
function Shell({ u, out }: { u: U; out: () => void }) {
  const [dark, setDark] = useState(() => localStorage.getItem('reviewflow-theme') === 'dark');
  React.useEffect(() => {
    document.documentElement.dataset.theme = dark ? 'dark' : 'light';
    localStorage.setItem('reviewflow-theme', dark ? 'dark' : 'light');
  }, [dark]);
  const visibleNav =
    u.role === 'ADMIN'
      ? [...nav, ['Audit', '/audit', ClipboardList] as const]
      : u.role === 'DEVELOPER'
        ? nav.filter(([n]) => n !== 'SLA' && n !== 'Analytics' && n !== 'GitHub repositories')
        : nav;
  return (
    <div className="layout">
      <aside>
        <div className="logo">
          <Code2 /> ReviewFlow
        </div>
        <small>WORKSPACE</small>
        {visibleNav.map(([n, p, I]) => (
          <Link
            key={p}
            aria-label={n}
            title={n}
            className={location.pathname === p ? 'sel' : ''}
            to={p}
          >
            <I size={17} />
            {n}
          </Link>
        ))}
        <div className="user">
          <b>{u.name}</b>
          <small>{u.role.replace('_', ' ')}</small>
          <button onClick={out}>
            <LogOut size={15} /> Sign out
          </button>
        </div>
      </aside>
      <section className="right">
        <header>
          Workspace　›　{visibleNav.find((x) => x[1] === location.pathname)?.[0] || 'Details'}
          <span>{u.name}</span>
          <button onClick={() => setDark(!dark)} aria-label="Toggle color theme">
            {dark ? 'Light theme' : 'Dark theme'}
          </button>
        </header>
        <main>
          <Routes>
            <Route path="/" element={<Dashboard u={u} />} />
            <Route path="/pull-requests" element={<Prs u={u} />} />
            <Route path="/pull-requests/new" element={<NewPr />} />
            <Route path="/pull-requests/:id" element={<Detail u={u} />} />
            <Route path="/assignments" element={<Assignments u={u} />} />
            <Route path="/workload" element={<WorkloadPage />} />
            <Route path="/developers" element={<Developers u={u} />} />
            <Route path="/sla" element={<SlaPage />} />
            <Route path="/stale" element={<DataPage title="Stale reviews" url="/stale" />} />
            <Route path="/notifications" element={<NotificationsPage />} />
            <Route path="/history" element={<DataPage title="Review history" url="/history" />} />
            <Route path="/analytics" element={<AnalyticsPage u={u} />} />
            <Route
              path="/integrations/github"
              element={
                u.role === 'DEVELOPER' ? (
                  <Navigate to="/" />
                ) : (
                  <GitHubIntegrationsPage api={api} user={u} />
                )
              }
            />
            <Route
              path="/audit"
              element={
                u.role === 'ADMIN' ? (
                  <DataPage title="Audit log" url="/admin/audit?limit=200" />
                ) : (
                  <Navigate to="/" />
                )
              }
            />
            <Route path="*" element={<Navigate to="/" />} />
          </Routes>
        </main>
      </section>
    </div>
  );
}
function useData(key: string, url: string) {
  return useQuery({ queryKey: [key], queryFn: () => api.get(url).then((r) => r.data) });
}
function Header({
  title,
  sub,
  action,
}: {
  title: string;
  sub: React.ReactNode;
  action?: React.ReactNode;
}) {
  return (
    <div className="heading">
      <div>
        <small>REVIEWFLOW WORKSPACE</small>
        <h1>{title}</h1>
        <p>{sub}</p>
      </div>
      {action}
    </div>
  );
}
function Metric({
  title,
  value,
  note,
  Icon,
}: {
  title: string;
  value: any;
  note: string;
  Icon: any;
}) {
  return (
    <div className="metric">
      <Icon />
      <small>{title}</small>
      <b>{value ?? '—'}</b>
      <span>{note}</span>
    </div>
  );
}
function Dashboard({ u }: { u: U }) {
  const { data: d, isLoading, error } = useData('dash', '/analytics/overview'),
    { data: t } = useData('trends', '/analytics/trends'),
    { data: p } = useData('prs', '/pull-requests');
  if (isLoading) return <p>Loading dashboard…</p>;
  if (error) return <p className="error">API unavailable.</p>;
  return (
    <>
      <Header
        title="Good morning"
        sub="Here's what's moving across your engineering reviews today."
        action={
          <Link className="primary" to="/pull-requests/new">
            <Plus size={16} /> New review
          </Link>
        }
      />
      <div className="metrics">
        <Metric
          title="Total pull requests"
          value={d?.totalPrs || 0}
          note="Across all teams"
          Icon={GitPullRequest}
        />
        <Metric
          title="Awaiting review"
          value={d?.pendingReviews || 0}
          note="Pending assignment"
          Icon={Clock3}
        />
        <Metric
          title="In progress"
          value={d?.inProgress || 0}
          note="Reviews underway"
          Icon={Activity}
        />
        <Metric
          title="Overdue"
          value={d?.overdue || 0}
          note="Need attention"
          Icon={AlertTriangle}
        />
      </div>
      <div className="grid">
        <div className="panel">
          <h2>Review activity · last 30 days</h2>
          <div className="chart">
            <ResponsiveContainer>
              <BC data={t || []}>
                <CartesianGrid strokeDasharray="3 3" />
                <XAxis dataKey="day" />
                <YAxis allowDecimals={false} />
                <Tooltip />
                <Bar dataKey="created" fill="#4d7fe0" />
              </BC>
            </ResponsiveContainer>
          </div>
        </div>
        <div className="panel">
          <h2>Team workload</h2>
          <Rows data={d?.workload || []} />
        </div>
        {u.role !== 'DEVELOPER' && <RepositoryHealth api={api} />}
        <div className="panel wide">
          <h2>Recent pull requests</h2>
          <PrTable rows={(p || []).slice(0, 6)} />
        </div>
      </div>
    </>
  );
}
function PrTable({ rows }: { rows: any[] }) {
  return (
    <table>
      <thead>
        <tr>
          <th>Request</th>
          <th>Repository</th>
          <th>Priority</th>
          <th>Status</th>
          <th>Deadline</th>
        </tr>
      </thead>
      <tbody>
        {rows.map((r) => (
          <tr key={r.id}>
            <td>
              <Link to={'/pull-requests/' + r.id}>
                <b>{r.title}</b>
              </Link>
              <small>
                #{r.external_id || r.id} · {r.creator || 'ReviewFlow'}
                {r.source_provider === 'GITHUB' && r.external_url && (
                  <>
                    {' '}
                    ·{' '}
                    <a href={r.external_url} target="_blank" rel="noreferrer">
                      Open on GitHub
                    </a>
                  </>
                )}
              </small>
            </td>
            <td>
              {r.repository}
              {r.source_provider === 'GITHUB' && <small>GitHub</small>}
            </td>
            <td>
              <Badge v={r.priority} />
            </td>
            <td>
              <Badge v={r.status} />
            </td>
            <td>{r.deadline ? new Date(r.deadline).toLocaleDateString() : '—'}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
function Badge({ v }: { v: string }) {
  return <span className="badge">{(v || '').replaceAll('_', ' ').toLowerCase()}</span>;
}
function Prs({ u }: { u: U }) {
  const [status, setStatus] = useState(''),
    [provider, setProvider] = useState(''),
    [repository, setRepository] = useState(''),
    [team, setTeam] = useState(''),
    [from, setFrom] = useState(''),
    [to, setTo] = useState(''),
    [page, setPage] = useState(0);
  const { data: teams } = useData('teams', '/teams');
  const params = {
    page,
    size: 50,
    ...(status ? { status } : {}),
    ...(provider ? { provider } : {}),
    ...(repository ? { repository } : {}),
    ...(team ? { teamId: team } : {}),
    ...(from ? { from } : {}),
    ...(to ? { to } : {}),
  };
  const { data, isLoading, error } = useQuery({
    queryKey: ['prs-list', params],
    queryFn: () => api.get('/pull-requests', { params }).then((r) => r.data),
  });
  function update(fn: (value: string) => void, value: string) {
    fn(value);
    setPage(0);
  }
  return (
    <>
      <Header
        title="Pull requests"
        sub="Track manual and GitHub pull requests across your team repositories."
        action={
          <Link className="primary" to="/pull-requests/new">
            <Plus size={16} /> New request
          </Link>
        }
      />
      <div className="panel">
        <div className="filters">
          <label>
            Status
            <select value={status} onChange={(e) => update(setStatus, e.target.value)}>
              <option value="">All visible</option>
              {[
                'PENDING_ASSIGNMENT',
                'ASSIGNED',
                'IN_REVIEW',
                'APPROVED',
                'CHANGES_REQUESTED',
                'REJECTED',
                'CLOSED',
                'CANCELLED',
              ].map((x) => (
                <option key={x}>{x}</option>
              ))}
            </select>
          </label>
          <label>
            Source
            <select value={provider} onChange={(e) => update(setProvider, e.target.value)}>
              <option value="">All sources</option>
              <option value="GITHUB">GitHub</option>
              <option value="MANUAL">Manual</option>
            </select>
          </label>
          <label>
            Repository
            <input
              value={repository}
              onChange={(e) => update(setRepository, e.target.value)}
              placeholder="Search repository"
            />
          </label>
          <label>
            Created from
            <input type="date" value={from} onChange={(e) => update(setFrom, e.target.value)} />
          </label>
          <label>
            Created through
            <input type="date" value={to} onChange={(e) => update(setTo, e.target.value)} />
          </label>
          {u.role === 'ADMIN' && (
            <label>
              Team
              <select value={team} onChange={(e) => update(setTeam, e.target.value)}>
                <option value="">All teams</option>
                {(teams || []).map((x: any) => (
                  <option key={x.id} value={x.id}>
                    {x.name}
                  </option>
                ))}
              </select>
            </label>
          )}
        </div>
        {isLoading ? (
          'Loading…'
        ) : error ? (
          <p className="error">Unable to load pull requests.</p>
        ) : (
          <>
            <PrTable rows={data || []} />
            <div className="pager">
              <button disabled={page === 0} onClick={() => setPage(page - 1)}>
                Previous
              </button>
              <span>Page {page + 1}</span>
              <button disabled={(data || []).length < 50} onClick={() => setPage(page + 1)}>
                Next
              </button>
            </div>
          </>
        )}
      </div>
    </>
  );
}
function NewPr() {
  const [err, se] = useState('');
  async function send(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    try {
      const { data } = await api.post('/pull-requests', {
        title: f.get('title'),
        repository: f.get('repository'),
        sourceBranch: f.get('sourceBranch'),
        targetBranch: f.get('targetBranch'),
        description: f.get('description'),
        skills: String(f.get('skills'))
          .split(',')
          .map((x) => x.trim())
          .filter(Boolean),
        priority: f.get('priority'),
        complexity: Number(f.get('complexity')),
      });
      qc.invalidateQueries();
      location.href = '/pull-requests/' + data.id;
    } catch {
      se('Could not create request.');
    }
  }
  return (
    <>
      <Header title="New pull request" sub="Add a request to the review queue." />
      <form className="panel form" onSubmit={send}>
        {err && <p className="error">{err}</p>}
        {[
          ['Title', 'title'],
          ['Repository', 'repository'],
          ['Source branch', 'sourceBranch'],
          ['Target branch', 'targetBranch'],
          ['Required skills (comma separated)', 'skills'],
        ].map(([l, n]) => (
          <label key={n}>
            {l}
            <input name={n} required={n !== 'skills'} />
          </label>
        ))}
        <label>
          Priority
          <select name="priority">
            <option>CRITICAL</option>
            <option>HIGH</option>
            <option selected>MEDIUM</option>
            <option>LOW</option>
          </select>
        </label>
        <label>
          Complexity
          <select name="complexity">
            <option value="1">Low</option>
            <option value="2" selected>
              Medium
            </option>
            <option value="3">High</option>
            <option value="4">Very high</option>
            <option value="5">Exceptional</option>
          </select>
        </label>
        <label>
          Description
          <textarea name="description" />
        </label>
        <button className="primary">Create request</button>
      </form>
    </>
  );
}
function Detail({ u }: { u: U }) {
  const { id } = useParams();
  const { data: p, isLoading } = useQuery({
    queryKey: ['pr', id],
    queryFn: () => api.get('/pull-requests/' + id).then((r) => r.data),
  });
  const [rec, sr] = useState<any[]>([]),
    [msg, sm] = useState('');
  async function suggest() {
    try {
      sr((await api.post('/assignments/recommend/' + id)).data);
    } catch (e: any) {
      sm(e.response?.data?.detail || 'Recommendations unavailable');
    }
  }
  async function assign(reviewerId: number) {
    try {
      await api.post('/assignments/assign', { prId: Number(p.id), reviewerId });
      sm('Reviewer assigned');
      qc.invalidateQueries();
    } catch (e: any) {
      sm(e.response?.data?.detail || 'Assignment failed');
    }
  }
  async function cancel() {
    try {
      await api.post(`/pull-requests/${id}/cancel`);
      sm('Pull request cancelled');
      qc.invalidateQueries();
    } catch (e: any) {
      sm(e.response?.data?.detail || 'Cancellation failed');
    }
  }
  async function comment(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    try {
      await api.post(`/pull-requests/${id}/comments`, { body: f.get('body') });
      e.currentTarget.reset();
      qc.invalidateQueries({ queryKey: ['pr', id] });
    } catch (e: any) {
      sm(e.response?.data?.detail || 'Comment could not be added');
    }
  }
  if (isLoading) return <p>Loading…</p>;
  const canManage = u.role !== 'DEVELOPER' || p.created_by === u.id;
  const canComment =
    u.role !== 'DEVELOPER' ||
    (p.assignments || []).some(
      (x: any) =>
        x.reviewer_id === u.id && ['ACCEPTED', 'IN_REVIEW', 'COMPLETED'].includes(x.status),
    );
  return (
    <>
      <Header
        title={p.title}
        sub={
          <>
            {p.repository} · {p.source_branch} → {p.target_branch}
            {p.source_provider === 'GITHUB' && p.external_url && (
              <>
                {' '}
                ·{' '}
                <a href={p.external_url} target="_blank" rel="noreferrer">
                  Open original GitHub pull request
                </a>
              </>
            )}
          </>
        }
        action={
          <div className="actions">
            {u.role !== 'DEVELOPER' && (
              <button className="primary" onClick={suggest}>
                Recommend reviewers
              </button>
            )}
            {canManage &&
              p.source_provider !== 'GITHUB' &&
              ['PENDING_ASSIGNMENT', 'ASSIGNED', 'IN_REVIEW'].includes(p.status) && (
                <button onClick={cancel}>Cancel request</button>
              )}
          </div>
        }
      />
      {msg && <p role="status">{msg}</p>}
      <div className="grid">
        <div className="panel">
          <Badge v={p.status} />
          <p>{p.description}</p>
          <h2>Reviewers</h2>
          <Rows data={p.assignments || []} />
          <h2>Comments</h2>
          {(p.comments || []).map((c: any) => (
            <p key={c.id}>
              <b>{c.author}</b> · {c.body}
            </p>
          ))}
          {canComment && (
            <form onSubmit={comment}>
              <label>
                Add a comment
                <textarea name="body" required maxLength={10000} />
              </label>
              <button>Post comment</button>
            </form>
          )}
          <h2>History</h2>
          {p.history?.map((h: any) => (
            <p key={h.id}>
              {h.event_type} · {h.description} · {h.actor || 'System'}
            </p>
          ))}
        </div>
        <div className="panel">
          <h2>Reviewer recommendations</h2>
          <Rows data={rec} onAssign={u.role === 'DEVELOPER' ? undefined : assign} />
        </div>
      </div>
    </>
  );
}
function Rows({ data, onAssign }: { data: any[]; onAssign?: (id: number) => void }) {
  if (!data?.length) return <p className="muted">No data available.</p>;
  return (
    <div className="rows">
      {data.map((x: any) => (
        <div key={x.id || x.developerId}>
          <b>
            {x.name ||
              x.reviewer ||
              x.title ||
              x.message ||
              x.action ||
              x.event_type ||
              x.detail ||
              x.description ||
              x.priority ||
              'Developer ' + (x.developerId || '')}
          </b>
          <small>
            {x.reason ||
              x.actor ||
              x.created_at ||
              `${x.activeReviews ?? x.currentWorkload ?? ''}/${x.capacity ?? ''} · ${x.level || x.status || x.kind || ''}`}
          </small>
          {x.score && <strong>{x.score}</strong>}
          {onAssign && x.developerId && (
            <button onClick={() => onAssign(x.developerId)}>Assign</button>
          )}
        </div>
      ))}
    </div>
  );
}
function DataPage({ title, url }: { title: string; url: string }) {
  const { data, isLoading, error } = useData(url, url);
  async function sim() {
    const ids = (await api.get('/pull-requests?status=PENDING_ASSIGNMENT')).data
      .slice(0, 5)
      .map((p: any) => p.id);
    const r = await api.post('/simulation/assignments', { prIds: ids });
    alert(JSON.stringify(r.data, null, 2));
  }
  return (
    <>
      <Header
        title={title}
        sub="Live data from your ReviewFlow workspace."
        action={
          title === 'Assignments' ? (
            <button className="primary" onClick={sim}>
              Simulate assignments
            </button>
          ) : undefined
        }
      />
      <div className="panel">
        {isLoading ? (
          'Loading…'
        ) : error ? (
          <p className="error">Could not load data.</p>
        ) : Array.isArray(data) ? (
          <Rows data={data} />
        ) : (
          Object.entries(data || {}).map(([k, v]) => (
            <div className="obj" key={k}>
              <h2>{k}</h2>
              {Array.isArray(v) ? (
                <Rows data={v as any[]} />
              ) : (
                <pre>{JSON.stringify(v, null, 2)}</pre>
              )}
            </div>
          ))
        )}
      </div>
    </>
  );
}
createRoot(document.getElementById('root')!).render(<App />);
function Developers({ u }: { u: U }) {
  const { data: users, isLoading, error } = useData('users', '/users'),
    { data: teams } = useData('teams', '/teams'),
    { data: skills } = useData(`skills-${u.id}`, `/users/${u.id}/skills`),
    [note, setNote] = useState(''),
    [available, setAvailable] = useState(true);
  React.useEffect(() => {
    if (users) setAvailable(!!users.find((x: any) => x.id === u.id)?.available);
  }, [users, u.id]);
  const admin = u.role === 'ADMIN',
    [editing, setEditing] = useState<any>(null),
    [editingTeam, setEditingTeam] = useState<any>(null);
  async function updateUser(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!editing) return;
    const f = new FormData(e.currentTarget);
    try {
      await api.put(`/users/${editing.id}`, {
        name: f.get('name'),
        email: f.get('email'),
        role: f.get('role'),
        teamId: f.get('teamId') ? Number(f.get('teamId')) : null,
        expertise: Number(f.get('expertise')),
        maxReviews: Number(f.get('maxReviews')),
      });
      setNote('Account updated; active sessions were revoked');
      setEditing(null);
      qc.invalidateQueries({ queryKey: ['users'] });
    } catch (e: any) {
      setNote(e.response?.data?.detail || 'Account update failed');
    }
  }
  async function saveProfile(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    try {
      await api.put(`/users/${u.id}/availability`, { available: f.get('available') === 'on' });
      const names = String(f.get('skills') || '')
        .split(',')
        .map((x) => x.trim())
        .filter(Boolean);
      await api.put(`/users/${u.id}/skills`, { skills: names.map((name) => ({ name, level: 3 })) });
      setNote('Profile updated');
      qc.invalidateQueries({ queryKey: [`skills-${u.id}`] });
    } catch (e: any) {
      setNote(e.response?.data?.detail || 'Profile update failed');
    }
  }
  async function createUser(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    try {
      await api.post('/users', {
        name: f.get('name'),
        email: f.get('email'),
        password: f.get('password'),
        role: f.get('role'),
        teamId: Number(f.get('teamId')),
        expertise: Number(f.get('expertise')),
        maxReviews: Number(f.get('maxReviews')),
      });
      setNote('Account created');
      e.currentTarget.reset();
      qc.invalidateQueries({ queryKey: ['users'] });
    } catch (e: any) {
      setNote(e.response?.data?.detail || 'Account creation failed');
    }
  }
  async function createTeam(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    try {
      await api.post('/teams', { name: new FormData(e.currentTarget).get('name') });
      setNote('Team created');
      e.currentTarget.reset();
      qc.invalidateQueries({ queryKey: ['teams'] });
    } catch (e: any) {
      setNote(e.response?.data?.detail || 'Team creation failed');
    }
  }
  async function updateTeam(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!editingTeam) return;
    try {
      await api.put(`/teams/${editingTeam.id}`, {
        name: new FormData(e.currentTarget).get('name'),
      });
      setNote('Team updated');
      setEditingTeam(null);
      qc.invalidateQueries({ queryKey: ['teams'] });
    } catch (e: any) {
      setNote(e.response?.data?.detail || 'Team update failed');
    }
  }
  async function deactivate(id: number) {
    if (!window.confirm('Deactivate this account? Existing sessions will be revoked.')) return;
    try {
      await api.put(`/users/${id}/active`, { active: false });
      qc.invalidateQueries({ queryKey: ['users'] });
    } catch (e: any) {
      setNote(e.response?.data?.detail || 'Could not deactivate account');
    }
  }
  return (
    <>
      <Header title="Developers" sub="Manage your profile and the reviewer directory." />
      {note && <p>{note}</p>}
      <div className="grid">
        <form className="panel form" onSubmit={saveProfile}>
          <h2>My reviewer profile</h2>
          <label>
            <input
              type="checkbox"
              name="available"
              checked={available}
              onChange={(e) => setAvailable(e.target.checked)}
            />{' '}
            Available for reviews
          </label>
          <label>
            Skills
            <input name="skills" defaultValue={(skills || []).map((x: any) => x.name).join(', ')} />
          </label>
          <button className="primary">Save profile</button>
        </form>
        {admin && (
          <>
            <form className="panel form" onSubmit={createUser}>
              <h2>Create account</h2>
              <label>
                Name
                <input name="name" required maxLength={140} />
              </label>
              <label>
                Email
                <input name="email" type="email" required />
              </label>
              <label>
                Temporary password
                <input name="password" type="password" minLength={12} required />
              </label>
              <label>
                Role
                <select name="role">
                  <option>DEVELOPER</option>
                  <option>TEAM_LEAD</option>
                  <option>ADMIN</option>
                </select>
              </label>
              <label>
                Team
                <select name="teamId" required>
                  {(teams || []).map((t: any) => (
                    <option key={t.id} value={t.id}>
                      {t.name}
                    </option>
                  ))}
                </select>
              </label>
              <label>
                Expertise (1–5)
                <input type="number" name="expertise" min="1" max="5" defaultValue="3" />
              </label>
              <label>
                Review capacity
                <input type="number" name="maxReviews" min="1" defaultValue="5" />
              </label>
              <button className="primary">Create account</button>
            </form>
            <form className="panel form" onSubmit={createTeam}>
              <h2>Create team</h2>
              <label>
                Team name
                <input name="name" required maxLength={120} />
              </label>
              <button>Create team</button>
            </form>
          </>
        )}
      </div>
      {editing && (
        <form className="panel form" onSubmit={updateUser}>
          <h2>Edit {editing.name}</h2>
          <label>
            Name
            <input name="name" required defaultValue={editing.name} />
          </label>
          <label>
            Email
            <input type="email" name="email" required defaultValue={editing.email} />
          </label>
          <label>
            Role
            <select name="role" defaultValue={editing.role}>
              <option>DEVELOPER</option>
              <option>TEAM_LEAD</option>
              <option>ADMIN</option>
            </select>
          </label>
          <label>
            Team
            <select name="teamId" defaultValue={editing.teamId || ''}>
              <option value="">No team</option>
              {(teams || []).map((t: any) => (
                <option key={t.id} value={t.id}>
                  {t.name}
                </option>
              ))}
            </select>
          </label>
          <label>
            Expertise
            <input
              type="number"
              name="expertise"
              min="1"
              max="5"
              defaultValue={editing.expertise}
            />
          </label>
          <label>
            Review capacity
            <input
              type="number"
              name="maxReviews"
              min="1"
              max="50"
              defaultValue={editing.maxReviews}
            />
          </label>
          <button className="primary">Save account</button>
          <button type="button" onClick={() => setEditing(null)}>
            Cancel
          </button>
        </form>
      )}
      {admin && (
        <div className="panel">
          <h2>Team management</h2>
          {(teams || []).map((t: any) => (
            <div key={t.id} className="rows">
              <div>
                <b>{t.name}</b>
                <small>{t.members} members</small>
                <button onClick={() => setEditingTeam(t)}>Edit</button>
              </div>
            </div>
          ))}
        </div>
      )}
      {editingTeam && (
        <form className="panel form" onSubmit={updateTeam}>
          <h2>Edit team {editingTeam.name}</h2>
          <label>
            Team name
            <input name="name" required maxLength={120} defaultValue={editingTeam.name} />
          </label>
          <button className="primary">Save team</button>
          <button type="button" onClick={() => setEditingTeam(null)}>
            Cancel
          </button>
        </form>
      )}
      <div className="panel">
        <h2>Reviewer directory</h2>
        {isLoading ? (
          'Loading…'
        ) : error ? (
          <p className="error">Unable to load directory.</p>
        ) : (
          <table>
            <thead>
              <tr>
                <th>Name</th>
                <th>Email</th>
                <th>Role</th>
                <th>Capacity</th>
                <th>Availability</th>
                {admin && <th />}
              </tr>
            </thead>
            <tbody>
              {(users || []).map((x: any) => (
                <tr key={x.id}>
                  <td>{x.name}</td>
                  <td>{x.email}</td>
                  <td>
                    <Badge v={x.role} />
                  </td>
                  <td>{x.maxReviews}</td>
                  <td>{x.available ? 'Available' : 'Away'}</td>
                  {admin && (
                    <td>
                      {x.id !== u.id && (
                        <>
                          <button onClick={() => setEditing(x)}>Edit</button>
                          <button onClick={() => deactivate(x.id)}>Deactivate</button>
                        </>
                      )}
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
function NotificationsPage() {
  const { data, isLoading, error } = useData('notifications', '/notifications'),
    [note, setNote] = useState('');
  async function mark(id: number) {
    await api.patch(`/notifications/${id}/read`);
    qc.invalidateQueries({ queryKey: ['notifications'] });
  }
  async function markAll() {
    await api.patch('/notifications/read-all');
    qc.invalidateQueries({ queryKey: ['notifications'] });
    setNote('All notifications marked read');
  }
  return (
    <>
      <Header
        title="Notifications"
        sub="Messages and operational alerts for your account."
        action={<button onClick={markAll}>Mark all read</button>}
      />
      {note && <p>{note}</p>}
      <div className="panel">
        {isLoading ? (
          'Loading…'
        ) : error ? (
          <p className="error">Unable to load notifications.</p>
        ) : !data?.length ? (
          <p className="muted">You’re all caught up.</p>
        ) : (
          data.map((n: any) => (
            <div className="rows" key={n.id}>
              <div>
                <b>{n.kind?.replaceAll('_', ' ')}</b>
                <p>{n.message}</p>
                <small>{new Date(n.created_at).toLocaleString()}</small>
                {!n.read_at && <button onClick={() => mark(n.id)}>Mark read</button>}
              </div>
            </div>
          ))
        )}
      </div>
    </>
  );
}
function WorkloadPage() {
  const { data, isLoading, error } = useData('workload', '/workload');
  return (
    <>
      <Header
        title="Reviewer workload"
        sub="Current active assignments compared with reviewer capacity."
      />
      <div className="grid">
        <div className="panel wide">
          <div className="chart">
            <ResponsiveContainer>
              <BC data={data || []}>
                <CartesianGrid strokeDasharray="3 3" />
                <XAxis dataKey="name" />
                <YAxis domain={[0, 100]} unit="%" />
                <Tooltip />
                <Bar dataKey="workloadPercent" fill="#4d7fe0" />
              </BC>
            </ResponsiveContainer>
          </div>
        </div>
        <div className="panel wide">
          {isLoading ? (
            'Loading…'
          ) : error ? (
            <p className="error">Unable to load workload.</p>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>Reviewer</th>
                  <th>Active reviews</th>
                  <th>Capacity</th>
                  <th>Load</th>
                  <th>Availability</th>
                </tr>
              </thead>
              <tbody>
                {(data || []).map((x: any) => (
                  <tr key={x.id}>
                    <td>{x.name}</td>
                    <td>{x.activeReviews}</td>
                    <td>{x.capacity}</td>
                    <td>
                      {x.workloadPercent}% · <Badge v={x.level} />
                    </td>
                    <td>{x.available ? 'Available' : 'Away'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      </div>
    </>
  );
}
function AnalyticsPage({ u }: { u: U }) {
  const [team, setTeam] = useState(''),
    [from, setFrom] = useState(() =>
      new Date(Date.now() - 29 * 86400000).toISOString().slice(0, 10),
    ),
    [to, setTo] = useState(() => new Date().toISOString().slice(0, 10)),
    { data: teams } = useData('teams', '/teams');
  const params = { ...(team ? { teamId: team } : {}), from, to };
  const {
      data: d,
      isLoading,
      error,
    } = useQuery({
      queryKey: ['analytics-overview', team, from, to],
      queryFn: () =>
        api
          .get('/analytics/overview', { params: team ? { teamId: team, from, to } : { from, to } })
          .then((r) => r.data),
    }),
    { data: t } = useQuery({
      queryKey: ['analytics-trends', team, from, to],
      queryFn: () => api.get('/analytics/trends', { params }).then((r) => r.data),
    });
  return (
    <>
      <Header title="Analytics" sub="Review volume, outcomes and reviewer capacity over time." />
      <div className="panel form">
        <label>
          From
          <input type="date" value={from} onChange={(e) => setFrom(e.target.value)} />
        </label>
        <label>
          To
          <input type="date" value={to} onChange={(e) => setTo(e.target.value)} />
        </label>
        {u.role === 'ADMIN' && (
          <label>
            Team
            <select value={team} onChange={(e) => setTeam(e.target.value)}>
              <option value="">All teams</option>
              {(teams || []).map((x: any) => (
                <option key={x.id} value={x.id}>
                  {x.name}
                </option>
              ))}
            </select>
          </label>
        )}
      </div>
      {isLoading ? (
        'Loading…'
      ) : error ? (
        <p className="error">Unable to load analytics.</p>
      ) : (
        <>
          <div className="metrics">
            <Metric
              title="Pull requests"
              value={d?.totalPrs || 0}
              note="In selected scope"
              Icon={GitPullRequest}
            />
            <Metric
              title="Waiting"
              value={d?.pendingReviews || 0}
              note="Awaiting review"
              Icon={Clock3}
            />
            <Metric
              title="In progress"
              value={d?.inProgress || 0}
              note="Being reviewed"
              Icon={Activity}
            />
            <Metric
              title="Overdue"
              value={d?.overdue || 0}
              note="Past target"
              Icon={AlertTriangle}
            />
          </div>
          <div className="grid">
            <div className="panel">
              <h2>Created pull requests</h2>
              <div className="chart">
                <ResponsiveContainer>
                  <BC data={t || []}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="day" />
                    <YAxis allowDecimals={false} />
                    <Tooltip />
                    <Bar dataKey="created" fill="#4d7fe0" />
                  </BC>
                </ResponsiveContainer>
              </div>
            </div>
            <div className="panel">
              <h2>Reviewer workload</h2>
              <Rows data={d?.workload || []} />
            </div>
            <div className="panel">
              <h2>Top reviewers</h2>
              <Rows data={d?.topReviewers || []} />
            </div>
            <div className="panel">
              <h2>Status distribution</h2>
              <div className="chart">
                <ResponsiveContainer>
                  <PieChart>
                    <Pie
                      data={d?.statusDistribution || []}
                      dataKey="count"
                      nameKey="status"
                      outerRadius={80}
                      label
                    >
                      {(d?.statusDistribution || []).map((_: any, i: number) => (
                        <Cell
                          key={i}
                          fill={
                            ['#4d7fe0', '#35a37b', '#e1a13a', '#ba5f69', '#8064bd', '#5a9bb5'][
                              i % 6
                            ]
                          }
                        />
                      ))}
                    </Pie>
                    <Tooltip />
                  </PieChart>
                </ResponsiveContainer>
              </div>
            </div>
          </div>
        </>
      )}
    </>
  );
}
function SlaPage() {
  const { data: d, isLoading, error } = useData('sla', '/sla/overview'),
    { data: policies } = useData('sla-policies', '/sla/policies'),
    [note, setNote] = useState('');
  async function save(priority: string, hours: number) {
    try {
      await api.put(`/sla/policies/${priority}`, { targetHours: hours });
      setNote(`${priority} target saved`);
      qc.invalidateQueries({ queryKey: ['sla-policies'] });
    } catch (e: any) {
      setNote(e.response?.data?.detail || 'Unable to save policy');
    }
  }
  return (
    <>
      <Header title="SLA monitoring" sub="Track review deadlines and configure priority targets." />
      {note && <p>{note}</p>}
      <div className="grid">
        <div className="panel">
          <h2>Priority targets</h2>
          {(policies || []).map((x: any) => (
            <label key={x.priority}>
              {x.priority} · hours
              <input
                type="number"
                min="1"
                max="720"
                defaultValue={x.targetHours}
                onBlur={(e) => {
                  const value = Number(e.currentTarget.value);
                  if (value > 0 && value <= 720 && value !== x.targetHours) save(x.priority, value);
                }}
              />
            </label>
          ))}
        </div>
        <div className="panel">
          <h2>Overdue</h2>
          {isLoading ? (
            'Loading…'
          ) : error ? (
            'Unable to load SLA data.'
          ) : (
            <Rows data={d?.overdue || []} />
          )}
        </div>
        <div className="panel">
          <h2>Due in four hours</h2>
          <Rows data={d?.upcoming || []} />
        </div>
      </div>
    </>
  );
}
function Assignments({ u }: { u: U }) {
  const { data, isLoading, error } = useData('assignments', '/assignments'),
    [simulation, setSimulation] = useState<any>(null);
  async function runSimulation() {
    const ids = (await api.get('/pull-requests?status=PENDING_ASSIGNMENT')).data
      .slice(0, 5)
      .map((p: any) => p.id);
    setSimulation((await api.post('/simulation/assignments', { prIds: ids })).data);
  }
  async function act(id: number, verb: string) {
    await api.post(`/assignments/${id}/${verb}`);
    qc.invalidateQueries();
  }
  async function decision(pr: number, status: string) {
    await api.post(`/pull-requests/${pr}/decision`, { status });
    qc.invalidateQueries();
  }
  return (
    <>
      <Header
        title="Assignments"
        sub="Review requests assigned to your account."
        action={
          u.role === 'DEVELOPER' ? undefined : (
            <button className="primary" onClick={runSimulation}>
              Simulate
            </button>
          )
        }
      />
      <div className="panel">
        {simulation && (
          <div className="obj">
            <h2>Projected assignments</h2>
            <Rows data={simulation.assignments} />
            <p>Unassigned pull requests: {simulation.unassignedPrIds?.join(', ') || 'None'}</p>
            <pre>{JSON.stringify(simulation.projectedWorkload, null, 2)}</pre>
          </div>
        )}
        {isLoading ? (
          'Loading…'
        ) : error ? (
          <p className="error">Unable to load assignments.</p>
        ) : (
          <table>
            <thead>
              <tr>
                <th>Request</th>
                <th>Reviewer</th>
                <th>Status</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              {(data || []).map((a: any) => (
                <tr key={a.id}>
                  <td>
                    <Link to={'/pull-requests/' + a.pr_id}>{a.title}</Link>
                  </td>
                  <td>{a.reviewer}</td>
                  <td>
                    <Badge v={a.status} />
                  </td>
                  <td>
                    {a.status === 'ASSIGNED' && (
                      <>
                        <button onClick={() => act(a.id, 'accept')}>Accept</button>
                        <button onClick={() => act(a.id, 'decline')}>Decline</button>
                      </>
                    )}
                    {a.status === 'ACCEPTED' && (
                      <button onClick={() => act(a.id, 'start')}>Start</button>
                    )}
                    {a.status === 'IN_REVIEW' && (
                      <button onClick={() => act(a.id, 'complete')}>Complete review</button>
                    )}
                    {a.status === 'COMPLETED' && (
                      <select
                        defaultValue=""
                        onChange={(e) => e.target.value && decision(a.pr_id, e.target.value)}
                      >
                        <option value="">Choose decision…</option>
                        <option>APPROVED</option>
                        <option>CHANGES_REQUESTED</option>
                        <option>REJECTED</option>
                      </select>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
