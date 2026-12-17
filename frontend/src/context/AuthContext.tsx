import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { loginRequest } from '../api/client';
import {
  clearAuthSession,
  loadAuthSession,
  saveAuthSession,
  UNAUTHORIZED_EVENT,
  type AuthSession,
  type AuthUser,
} from '../utils/authStorage';

export interface AuthContextValue {
  token: string | null;
  user: AuthUser | null;
  isAuthenticated: boolean;
  login: (identifier: string, password: string) => Promise<AuthSession>;
  logout: () => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

/**
 * Provider quản lý phiên đăng nhập (token + user) đồng bộ với localStorage
 * và tự động xóa phiên khi API trả về 401.
 */
export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<AuthSession | null>(() => {
    const loaded = loadAuthSession();
    if (loaded?.user?.name === 'Minh Sáng') {
      const normalized: AuthSession = {
        ...loaded,
        user: { ...loaded.user, name: 'minh sang' },
      };
      saveAuthSession(normalized);
      return normalized;
    }
    return loaded;
  });

  useEffect(() => {
    const handleUnauthorized = () => {
      clearAuthSession();
      setSession(null);
    };
    window.addEventListener(UNAUTHORIZED_EVENT, handleUnauthorized);
    return () => window.removeEventListener(UNAUTHORIZED_EVENT, handleUnauthorized);
  }, []);

  const login = useCallback(async (identifier: string, password: string) => {
    const nextSession = await loginRequest(identifier, password);
    saveAuthSession(nextSession);
    setSession(nextSession);
    return nextSession;
  }, []);

  const logout = useCallback(() => {
    clearAuthSession();
    setSession(null);
  }, []);

  const value = useMemo<AuthContextValue>(
    () => ({
      token: session?.token ?? null,
      user: session?.user ?? null,
      isAuthenticated: Boolean(session?.token),
      login,
      logout,
    }),
    [session, login, logout]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

/** Hook truy cập trạng thái xác thực hiện tại. */
export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth phải được gọi bên trong AuthProvider');
  }
  return ctx;
}
