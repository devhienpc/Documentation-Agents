/**
 * Một dự án đã phân tích trong Kho tài liệu (chuẩn bị sẵn cho GET /api/library).
 */
export interface LibraryProject {
  projectId: string;
  name: string;
  repoUrl: string;
  branch: string;
  commitSha: string;
  analyzedAt: string;
  totalDocs: number;
  staleCount: number;
}

/**
 * Cấu trúc phản hồi kỳ vọng từ endpoint GET /api/library.
 */
export interface LibraryResponse {
  projects: LibraryProject[];
}

export const MOCK_LIBRARY_PROJECTS: LibraryProject[] = [
  {
    projectId: '1',
    name: 'TodoAppCloud',
    repoUrl: 'https://github.com/LeMinhSang2k5/TodoAppCloud',
    branch: 'main',
    commitSha: 'e5588cb3a91c4d7f8820a1b2c3d4e5f67890abcd',
    analyzedAt: '2026-12-15',
    totalDocs: 26,
    staleCount: 3,
  },
  {
    projectId: '2',
    name: 'DocsPortal-Backend',
    repoUrl: 'https://github.com/LeMinhSang2k5/Documentation-Agents',
    branch: 'main',
    commitSha: 'f9d5bb94c81e2a3b4c5d6e7f8a9b0c1d2e3f4a5b',
    analyzedAt: '2026-12-14',
    totalDocs: 18,
    staleCount: 0,
  },
  {
    projectId: '3',
    name: 'E-Commerce-Gateway',
    repoUrl: 'https://github.com/team-backend/ecommerce-gateway',
    branch: 'develop',
    commitSha: 'a419c7e2f8b0123456789abcdef0123456789abc',
    analyzedAt: '2026-12-12',
    totalDocs: 42,
    staleCount: 5,
  },
  {
    projectId: '4',
    name: 'Auth-Microservice',
    repoUrl: 'https://github.com/team-backend/auth-microservice',
    branch: 'release/v2',
    commitSha: '7c2e81b9d40a11223344556677889900aabbccdd',
    analyzedAt: '2026-12-10',
    totalDocs: 14,
    staleCount: 0,
  },
];
