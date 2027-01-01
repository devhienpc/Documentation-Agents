import type { ReactNode } from 'react';
import { Link, Navigate, useLocation } from 'react-router-dom';
import { FORBIDDEN_MESSAGE } from '../api/client';
import { useAuth } from '../context/AuthContext';
import { hasSessionExpiredNotice, saveRedirectPath, type UserRole } from '../utils/authStorage';

export interface ProtectedRouteProps {
  children: ReactNode;
  allowedRoles?: UserRole[];
}

/**
 * Bảo vệ route theo đăng nhập và vai trò (RBAC):
 * - Chưa đăng nhập -> chuyển hướng về /login kèm redirect path.
 * - Đăng nhập nhưng vượt quyền -> chặn hiển thị và báo "Bạn không có quyền sử dụng chức năng này".
 */
export default function ProtectedRoute({ children, allowedRoles }: ProtectedRouteProps) {
  const { isAuthenticated, user, hasRole } = useAuth();
  const location = useLocation();

  if (!isAuthenticated) {
    const returnTo = `${location.pathname}${location.search}`;
    saveRedirectPath(returnTo);
    const expiredQuery = hasSessionExpiredNotice() ? '&reason=session_expired' : '';
    const loginTarget =
      returnTo && !returnTo.startsWith('/login')
        ? `/login?redirect=${encodeURIComponent(returnTo)}${expiredQuery}`
        : expiredQuery
          ? '/login?reason=session_expired'
          : '/login';
    return <Navigate to={loginTarget} state={{ from: returnTo }} replace />;
  }

  if (allowedRoles && allowedRoles.length > 0 && !hasRole(...allowedRoles)) {
    return (
      <div className="rbac-denied-page" role="alert">
        <section className="rbac-denied-card" aria-labelledby="rbac-denied-heading">
          <div className="rbac-denied-badge">HTTP 403 · Không đủ quyền</div>
          <h1 id="rbac-denied-heading" className="rbac-denied-title">
            {FORBIDDEN_MESSAGE}
          </h1>
          <p className="rbac-denied-desc">
            Tài khoản hiện tại của bạn đang có vai trò{' '}
            <code className="rbac-denied-role">{user?.role ?? 'VIEWER'}</code>, không được phép
            truy cập đường dẫn <code>{location.pathname}</code>.
          </p>
          <div className="rbac-denied-actions">
            <Link to="/library" className="rbac-denied-btn">
              Quay về Kho
            </Link>
          </div>
        </section>
      </div>
    );
  }

  return <>{children}</>;
}
