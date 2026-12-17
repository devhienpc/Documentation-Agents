import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { ApiError, apiFetch, loginRequest } from '../api/client';
import {
  clearAuthSession,
  loadAuthSession,
  normalizeUserRole,
  saveAuthSession,
  UNAUTHORIZED_EVENT,
  type AuthSession,
  type AuthUser,
  type UserRole,
} from '../utils/authStorage';

export interface AuthContextValue {
  token: string | null;
  user: AuthUser | null;
  isAuthenticated: boolean;
  login: (identifier: string, password: string) => Promise<AuthSession>;
  logout: () => void;
  hasRole: (...roles: UserRole[]) => boolean;
}

const AuthContext = createContext<AuthContextValue | null>(null);

/**
 * Provider quản lý phiên đăng nhập (JWT token + vai trò VIEWER/DEV/ADMIN)
 * đồng bộ với localStorage và tự động đăng xuất khi nhận sự kiện 401.
 */
export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<AuthSession | null>(() => loadAuthSession());

  const logout = useCallback(() => {
    clearAuthSession();
    setSession(null);
  }, []);

  const login = useCallback(async (identifier: string, password: string) => {
    const nextSession = await loginRequest(identifier, password);
    saveAuthSession(nextSession);
    setSession(nextSession);
    return nextSession;
  }, []);

  useEffect(() => {
    const handleUnauthorized = () => {
      clearAuthSession();
      setSession(null);
    };
    window.addEventListener(UNAUTHORIZED_EVENT, handleUnauthorized);
    return () => window.removeEventListener(UNAUTHORIZED_EVENT, handleUnauthorized);
  }, []);

  // Nếu có JWT thật, đồng bộ lại thông tin /api/me (nếu backend chưa bật /api/me thì giữ nguyên phiên hiện tại)
  useEffect(() => {
    if (!session?.token || session.token.startsWith('mock-jwt-token-')) {
      return;
    }
    const controller = new AbortController();
    apiFetch<{ id?: number; username?: string; email?: string; name?: string; role?: string }>(
      '/api/me',
      { signal: controller.signal }
    )
      .then((me) => {
        if (!me || controller.signal.aborted) {
          return;
        }
        const nextSession: AuthSession = {
          token: session.token,
          user: {
            id: typeof me.id === 'number' ? me.id : session.user.id,
            username: me.username ?? session.user.username,
            email: me.email ?? session.user.email,
            name: me.name ?? me.username ?? session.user.name,
            role: normalizeUserRole(me.role ?? session.user.role),
          },
        };
        saveAuthSession(nextSession);
        setSession(nextSession);
      })
      .catch((err) => {
        if (err instanceof ApiError && err.kind === 'auth') {
          clearAuthSession();
          setSession(null);
        }
      });

    return () => controller.abort();
  }, [session?.token, session?.user.email, session?.user.id, session?.user.name, session?.user.role, session?.user.username]);

  const hasRole = useCallback(
    (...roles: UserRole[]) => {
      if (!session?.user) {
        return false;
      }
      if (roles.length === 0) {
        return true;
      }
      return roles.includes(session.user.role);
    },
    [session]
  );

  const value = useMemo<AuthContextValue>(
    () => ({
      token: session?.token ?? null,
      user: session?.user ?? null,
      isAuthenticated: Boolean(session?.token),
      login,
      logout,
      hasRole,
    }),
    [session, login, logout, hasRole]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth phải được dùng bên trong <AuthProvider>.');
  }
  return ctx;
}

export function useOptionalAuth(): AuthContextValue | null {
  return useContext(AuthContext);
}
