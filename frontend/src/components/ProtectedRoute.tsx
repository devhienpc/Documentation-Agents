import type { ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { saveRedirectPath } from '../utils/authStorage';

/**
 * Bảo vệ các route yêu cầu đăng nhập:
 * Nếu chưa có token, lưu lại pathname + search hiện tại và chuyển hướng về /login.
 */
export default function ProtectedRoute({ children }: { children: ReactNode }) {
  const { isAuthenticated } = useAuth();
  const location = useLocation();

  if (!isAuthenticated) {
    const returnTo = `${location.pathname}${location.search}`;
    saveRedirectPath(returnTo);
    const loginTarget =
      returnTo && !returnTo.startsWith('/login')
        ? `/login?redirect=${encodeURIComponent(returnTo)}`
        : '/login';
    return <Navigate to={loginTarget} state={{ from: returnTo }} replace />;
  }

  return <>{children}</>;
}
