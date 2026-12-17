import { useState, type FormEvent } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { ApiError } from '../api/client';
import { useAuth } from '../context/AuthContext';
import { consumeRedirectPath } from '../utils/authStorage';

function resolveRedirectTarget(
  stateFrom: string | undefined,
  search: string,
  fallback = '/library'
): string {
  if (stateFrom && !stateFrom.startsWith('/login') && !stateFrom.startsWith('/register')) {
    return stateFrom;
  }
  const queryRedirect = new URLSearchParams(search).get('redirect');
  if (
    queryRedirect &&
    queryRedirect.startsWith('/') &&
    !queryRedirect.startsWith('/login') &&
    !queryRedirect.startsWith('/register')
  ) {
    return queryRedirect;
  }
  return fallback;
}

/**
 * Trang đăng nhập (/login): hỗ trợ ẩn/hiện mật khẩu, trạng thái loading
 * và thông báo lỗi rõ ràng.
 */
export default function LoginPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const { isAuthenticated, login } = useAuth();

  const locationState = location.state as {
    from?: string;
    registeredMessage?: string;
    prefillIdentifier?: string;
  } | null;

  const [identifier, setIdentifier] = useState<string>(
    locationState?.prefillIdentifier ?? ''
  );
  const [password, setPassword] = useState<string>('');
  const [showPassword, setShowPassword] = useState<boolean>(false);
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(
    locationState?.registeredMessage ?? null
  );

  const stateFrom = locationState?.from;

  if (isAuthenticated) {
    const target = resolveRedirectTarget(stateFrom, location.search, '/library');
    return <Navigate to={target} replace />;
  }

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    setErrorMessage(null);
    setSuccessMessage(null);
    setIsSubmitting(true);

    try {
      await login(identifier, password);
      const saved = consumeRedirectPath('/library');
      const destination = resolveRedirectTarget(stateFrom, location.search, saved);
      navigate(destination, { replace: true });
    } catch (err) {
      if (err instanceof ApiError) {
        setErrorMessage(
          err.status === 401
            ? 'Email, tên đăng nhập hoặc mật khẩu không chính xác.'
            : err.message
        );
      } else if (err instanceof Error) {
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Đăng nhập thất bại. Vui lòng thử lại.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <div className="login-page">
      <div className="login-card" role="region" aria-labelledby="login-heading">
        <div className="login-card-head">
          <span className="login-brand">Docs Portal</span>
          <h1 id="login-heading" className="login-title">
            Đăng nhập hệ thống
          </h1>
          <p className="login-subtitle">
            Đăng nhập để truy cập kho tài liệu kỹ thuật và hỏi đáp mã nguồn.
          </p>
        </div>

        <form className="login-form" onSubmit={handleSubmit} noValidate>
          <div className="login-field">
            <label htmlFor="login-identifier" className="login-label">
              Email hoặc tên đăng nhập
            </label>
            <input
              id="login-identifier"
              type="text"
              className="login-input"
              placeholder="name@company.com"
              autoComplete="username"
              value={identifier}
              onChange={(e) => setIdentifier(e.target.value)}
              disabled={isSubmitting}
            />
          </div>

          <div className="login-field">
            <label htmlFor="login-password" className="login-label">
              Mật khẩu
            </label>
            <div className="login-password-wrap">
              <input
                id="login-password"
                type={showPassword ? 'text' : 'password'}
                className="login-input login-input--password"
                placeholder="Nhập mật khẩu"
                autoComplete="current-password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                disabled={isSubmitting}
              />
              <button
                type="button"
                className="login-password-toggle"
                onClick={() => setShowPassword((prev) => !prev)}
                aria-label={showPassword ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
                title={showPassword ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
                disabled={isSubmitting}
              >
                {showPassword ? (
                  <svg
                    width="17"
                    height="17"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    strokeWidth="1.8"
                    strokeLinecap="round"
                    strokeLinejoin="round"
                    aria-hidden="true"
                  >
                    <path d="M17.94 17.94A10.94 10.94 0 0 1 12 20c-7 0-11-8-11-8a21.77 21.77 0 0 1 5.06-6.94" />
                    <path d="M9.9 4.24A10.94 10.94 0 0 1 12 4c7 0 11 8 11 8a21.8 21.8 0 0 1-3.17 4.49" />
                    <path d="M14.12 14.12a3 3 0 1 1-4.24-4.24" />
                    <line x1="1" y1="1" x2="23" y2="23" />
                  </svg>
                ) : (
                  <svg
                    width="17"
                    height="17"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    strokeWidth="1.8"
                    strokeLinecap="round"
                    strokeLinejoin="round"
                    aria-hidden="true"
                  >
                    <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8Z" />
                    <circle cx="12" cy="12" r="3" />
                  </svg>
                )}
              </button>
            </div>
          </div>

          {successMessage && (
            <div className="login-success" role="status">
              {successMessage}
            </div>
          )}

          {errorMessage && (
            <div className="login-error" role="alert">
              {errorMessage}
            </div>
          )}

          <button
            type="submit"
            className="login-submit"
            disabled={isSubmitting}
          >
            {isSubmitting ? 'Đang đăng nhập...' : 'Đăng nhập'}
          </button>
        </form>

        <p className="login-switch">
          Chưa có tài khoản?{' '}
          <Link to="/register" className="login-switch-link">
            Đăng ký ngay
          </Link>
        </p>
      </div>
    </div>
  );
}
