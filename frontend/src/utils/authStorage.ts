export type UserRole = 'VIEWER' | 'DEV' | 'ADMIN';

export interface AuthUser {
  id?: number;
  username?: string;
  name: string;
  email?: string;
  role: UserRole;
}

export interface AuthSession {
  token: string;
  user: AuthUser;
}

const TOKEN_KEY = 'docs_portal_auth_token';
const USER_KEY = 'docs_portal_auth_user';
const REDIRECT_KEY = 'docs_portal_redirect_after_login';
const SESSION_EXPIRED_KEY = 'docs_portal_session_expired_notice';

export const UNAUTHORIZED_EVENT = 'docs-portal:unauthorized';
export const FORBIDDEN_EVENT = 'docs-portal:forbidden';

export function normalizeUserRole(raw?: string | null): UserRole {
  const upper = (raw ?? '').trim().toUpperCase();
  if (upper === 'ADMIN' || upper === 'ROLE_ADMIN') {
    return 'ADMIN';
  }
  if (upper === 'DEV' || upper === 'DEVELOPER' || upper === 'ROLE_DEV') {
    return 'DEV';
  }
  return 'VIEWER';
}

export function loadAuthSession(): AuthSession | null {
  if (typeof window === 'undefined') {
    return null;
  }
  try {
    const token = window.localStorage.getItem(TOKEN_KEY);
    const rawUser = window.localStorage.getItem(USER_KEY);
    if (!token || !rawUser) {
      return null;
    }
    const parsed = JSON.parse(rawUser) as Partial<AuthUser>;
    if (!parsed || typeof parsed.name !== 'string' || typeof parsed.role !== 'string') {
      return null;
    }
    return {
      token,
      user: {
        id: typeof parsed.id === 'number' ? parsed.id : undefined,
        username: typeof parsed.username === 'string' ? parsed.username : undefined,
        name: parsed.name,
        email: typeof parsed.email === 'string' ? parsed.email : undefined,
        role: normalizeUserRole(parsed.role),
      },
    };
  } catch {
    return null;
  }
}

export function getAuthToken(): string | null {
  if (typeof window === 'undefined') {
    return null;
  }
  try {
    return window.localStorage.getItem(TOKEN_KEY);
  } catch {
    return null;
  }
}

export function saveAuthSession(session: AuthSession): void {
  if (typeof window === 'undefined') {
    return;
  }
  try {
    window.localStorage.setItem(TOKEN_KEY, session.token);
    window.localStorage.setItem(USER_KEY, JSON.stringify(session.user));
  } catch {
    // Bỏ qua nếu trình duyệt chặn storage
  }
}

export function clearAuthSession(): void {
  if (typeof window === 'undefined') {
    return;
  }
  try {
    window.localStorage.removeItem(TOKEN_KEY);
    window.localStorage.removeItem(USER_KEY);
  } catch {
    // Bỏ qua nếu trình duyệt chặn storage
  }
}

export function saveRedirectPath(path: string): void {
  if (typeof window === 'undefined' || !path || path.startsWith('/login')) {
    return;
  }
  try {
    window.sessionStorage.setItem(REDIRECT_KEY, path);
  } catch {
    // Bỏ qua nếu trình duyệt chặn storage
  }
}

export function consumeRedirectPath(fallback = '/library'): string {
  if (typeof window === 'undefined') {
    return fallback;
  }
  try {
    const saved = window.sessionStorage.getItem(REDIRECT_KEY);
    if (saved) {
      window.sessionStorage.removeItem(REDIRECT_KEY);
      if (!saved.startsWith('/login')) {
        return saved;
      }
    }
  } catch {
    // Bỏ qua nếu trình duyệt chặn storage
  }
  return fallback;
}

export function saveSessionExpiredNotice(message: string): void {
  if (typeof window === 'undefined' || !message) {
    return;
  }
  try {
    window.sessionStorage.setItem(SESSION_EXPIRED_KEY, message);
  } catch {
    // Bỏ qua nếu trình duyệt chặn storage
  }
}

export function hasSessionExpiredNotice(): boolean {
  if (typeof window === 'undefined') {
    return false;
  }
  try {
    return Boolean(window.sessionStorage.getItem(SESSION_EXPIRED_KEY));
  } catch {
    return false;
  }
}

export function consumeSessionExpiredNotice(): string | null {
  if (typeof window === 'undefined') {
    return null;
  }
  try {
    const saved = window.sessionStorage.getItem(SESSION_EXPIRED_KEY);
    if (saved) {
      window.sessionStorage.removeItem(SESSION_EXPIRED_KEY);
      return saved;
    }
  } catch {
    // Bỏ qua nếu trình duyệt chặn storage
  }
  return null;
}

export function notifyUnauthorized(currentPath?: string, reasonMessage?: string): void {
  clearAuthSession();
  if (typeof window === 'undefined') {
    return;
  }
  const path = currentPath ?? `${window.location.pathname}${window.location.search}`;
  saveRedirectPath(path);
  const message =
    reasonMessage || 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại để tiếp tục.';
  saveSessionExpiredNotice(message);
  window.dispatchEvent(
    new CustomEvent(UNAUTHORIZED_EVENT, {
      detail: { path, message },
    })
  );
}

export function notifyForbidden(message: string, path?: string): void {
  if (typeof window === 'undefined') {
    return;
  }
  window.dispatchEvent(
    new CustomEvent(FORBIDDEN_EVENT, {
      detail: { message, path },
    })
  );
}
