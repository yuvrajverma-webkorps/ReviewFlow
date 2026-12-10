import React from 'react';
import { describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { GitHubIntegrationsPage } from './GitHubIntegrations';

describe('GitHub repository setup', () => {
  it('shows the repository connection flow without asking team leads to choose another team', async () => {
    const api = {
      get: vi.fn().mockResolvedValue({ data: [] }),
      post: vi.fn(),
      put: vi.fn(),
      delete: vi.fn(),
    };
    render(<GitHubIntegrationsPage api={api} user={{ id: 12, role: 'TEAM_LEAD', teamId: 3 }} />);

    expect(await screen.findByRole('heading', { name: 'GitHub repositories' })).toBeInTheDocument();
    expect(screen.getByLabelText('GitHub personal access token')).toBeInTheDocument();
    expect(screen.queryByLabelText('ReviewFlow team')).not.toBeInTheDocument();
    expect(screen.getByText(/token is encrypted before storage/i)).toBeInTheDocument();
  });

  it('connects, selects, syncs and disconnects a repository through the visible controls', async () => {
    const user = userEvent.setup();
    let disconnected = false;
    let connectionReads = 0;
    const connection = {
      id: 41,
      account_login: 'review-author',
      teamName: 'Platform',
      selectedRepositories: 0,
      lastSyncStatus: 'NEVER',
    };
    const repositories = [
      {
        id: 72,
        fullName: 'acme/platform',
        htmlUrl: 'https://github.com/acme/platform',
        defaultBranch: 'main',
        isPrivate: true,
        selected: false,
        lastSyncStatus: 'NEVER',
      },
    ];
    const api = {
      get: vi.fn(async (url: string) => ({
        data: url.includes('/repositories')
          ? repositories
          : disconnected
            ? []
            : ++connectionReads === 1
              ? []
              : [connection],
      })),
      post: vi.fn(async (url: string) => ({
        data: url.endsWith('/sync')
          ? { status: 'OK', imported: 2, updated: 1, repositories: 1, errors: [] }
          : { id: 41, accountLogin: 'review-author' },
      })),
      put: vi.fn().mockResolvedValue({ data: {} }),
      delete: vi.fn(async () => {
        disconnected = true;
        return { data: {} };
      }),
    };
    vi.stubGlobal(
      'confirm',
      vi.fn(() => true),
    );
    render(<GitHubIntegrationsPage api={api} user={{ id: 12, role: 'TEAM_LEAD', teamId: 3 }} />);

    const token = screen.getByLabelText('GitHub personal access token');
    await user.type(token, 'github_pat_test_only');
    await user.click(screen.getByRole('button', { name: /verify and connect/i }));
    expect(await screen.findByText(/Connected GitHub account review-author/i)).toBeInTheDocument();
    expect(api.post).toHaveBeenCalledWith('/integrations/github/connections', {
      token: 'github_pat_test_only',
      teamId: 3,
    });
    await waitFor(() => expect(token).toHaveValue(''));
    expect(await screen.findByText('acme/platform')).toBeInTheDocument();

    await user.click(screen.getByRole('checkbox', { name: /acme\/platform/i }));
    await user.click(screen.getByRole('button', { name: /save selection/i }));
    await waitFor(() =>
      expect(api.put).toHaveBeenCalledWith('/integrations/github/connections/41/repositories', {
        repositoryIds: [72],
      }),
    );

    await user.click(screen.getByRole('button', { name: /sync now/i }));
    expect(await screen.findByText(/2 new pull requests, 1 refreshed/i)).toBeInTheDocument();
    expect(api.post).toHaveBeenCalledWith('/integrations/github/connections/41/sync');

    await user.click(screen.getByRole('button', { name: 'Disconnect review-author' }));
    await waitFor(() =>
      expect(api.delete).toHaveBeenCalledWith('/integrations/github/connections/41'),
    );
    expect(await screen.findByText(/No GitHub accounts are connected yet/i)).toBeInTheDocument();
  });
});
