export interface AuthUser {
  name: string;
  role: string;
}

export interface AuthSession {
  token: string;
  user: AuthUser;
}

const TOKEN_KEY = 'docs_portal_auth_token';
const USER_KEY = 'docs_portal_auth_user';
const REDIRECT_KEY = 'docs_portal_redirect_after_login';

export const UNAUTHORIZED_EVENT = 'docs-portal:unauthorized';

/** Đọc phiên đăng nhập đã lưu từ localStorage (trả về null nếu thiếu hoặc lỗi). */
export function loadAuthSession(): AuthSession | null {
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
    return { token, user: { name: parsed.name, role: parsed.role } };
  } catch {
    return null;
  }
}

export function getAuthToken(): string | null {
  try {
    return window.localStorage.getItem(TOKEN_KEY);
  } catch {
    return null;
  }
}

/** Lưu token và thông tin user vào localStorage. */
export function saveAuthSession(session: AuthSession): void {
  try {
    window.localStorage.setItem(TOKEN_KEY, session.token);
    window.localStorage.setItem(USER_KEY, JSON.stringify(session.user));
  } catch {
    // Bỏ qua nếu trình duyệt chặn storage
  }
}

/** Xóa token và user khỏi localStorage. */
export function clearAuthSession(): void {
  try {
    window.localStorage.removeItem(TOKEN_KEY);
    window.localStorage.removeItem(USER_KEY);
  } catch {
    // Bỏ qua nếu trình duyệt chặn storage
  }
}

/** Lưu lại đường dẫn (pathname + search) trước khi chuyển hướng về /login. */
export function saveRedirectPath(path: string): void {
  if (!path || path.startsWith('/login')) {
    return;
  }
  try {
    window.sessionStorage.setItem(REDIRECT_KEY, path);
  } catch {
    // Bỏ qua nếu trình duyệt chặn storage
  }
}

/** Đọc đường dẫn đã lưu để quay lại sau khi đăng nhập thành công. */
export function consumeRedirectPath(fallback = '/library'): string {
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
