import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, apiFetch, FORBIDDEN_MESSAGE } from './client';
import {
  deleteLibraryProject,
  fetchLibraryProjects,
  findDuplicateLibraryProject,
  normalizeGithubRepoUrl,
} from './libraryApi';
import type { LibraryProject } from '../data/mockLibraryData';
import { normalizeUserRole } from '../utils/authStorage';

describe('normalizeUserRole', () => {
  it('normalizes VIEWER, DEV, and ADMIN roles case-insensitively', () => {
    expect(normalizeUserRole('viewer')).toBe('VIEWER');
    expect(normalizeUserRole('ROLE_DEV')).toBe('DEV');
    expect(normalizeUserRole('Developer')).toBe('DEV');
    expect(normalizeUserRole('admin')).toBe('ADMIN');
    expect(normalizeUserRole(undefined)).toBe('VIEWER');
  });
});

describe('apiFetch 403 Forbidden handling', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('throws forbidden ApiError with consistent Vietnamese message on HTTP 403', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 403,
        statusText: 'Forbidden',
        json: async () => ({ message: 'Access denied' }),
      })
    );

    await expect(apiFetch('/api/users')).rejects.toMatchObject({
      name: 'ApiError',
      kind: 'forbidden',
      status: 403,
      message: FORBIDDEN_MESSAGE,
    });
  });
});

describe('libraryApi duplicate check & fallback', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('normalizes GitHub URLs and detects duplicates regardless of .git or trailing slash', () => {
    const projects: LibraryProject[] = [
      {
        projectId: '1',
        name: 'TodoAppCloud',
        repoUrl: 'https://github.com/LeMinhSang2k5/TodoAppCloud',
        branch: 'main',
        commitSha: 'e5588cb3',
        analyzedAt: '2026-12-15',
        totalDocs: 26,
        staleCount: 3,
      },
    ];

    expect(normalizeGithubRepoUrl('https://github.com/LeMinhSang2k5/TodoAppCloud.git/')).toBe(
      'https://github.com/leminhsang2k5/todoappcloud'
    );
    expect(
      findDuplicateLibraryProject('https://github.com/leminhsang2k5/TodoAppCloud.git/', projects)
    )?.toMatchObject({ projectId: '1', name: 'TodoAppCloud' });
    expect(
      findDuplicateLibraryProject('https://github.com/other/new-repo', projects)
    ).toBeUndefined();
  });

  it('propagates 403 Forbidden instead of swallowing it in fetchLibraryProjects', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 403,
        statusText: 'Forbidden',
        json: async () => ({ message: 'Forbidden' }),
      })
    );

    await expect(fetchLibraryProjects()).rejects.toBeInstanceOf(ApiError);
    await expect(fetchLibraryProjects()).rejects.toMatchObject({ kind: 'forbidden' });
  });

  it('calls DELETE /api/projects/{id} and handles 204 success and 403 Forbidden', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 204,
      text: async () => '',
    });
    vi.stubGlobal('fetch', fetchMock);

    await expect(deleteLibraryProject('12', false)).resolves.toBeUndefined();
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining('/api/projects/12'),
      expect.objectContaining({ method: 'DELETE' })
    );

    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 403,
        statusText: 'Forbidden',
        json: async () => ({ message: 'Forbidden' }),
      })
    );
    await expect(deleteLibraryProject('12', false)).rejects.toMatchObject({
      kind: 'forbidden',
      status: 403,
      message: FORBIDDEN_MESSAGE,
    });
  });
});
