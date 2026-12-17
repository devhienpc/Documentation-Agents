import { useState, type FormEvent } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import {
  ApiError,
  IS_MOCK_AUTH_ENABLED,
  MOCK_SAMPLE_ACCOUNTS,
  type MockSampleAccount,
} from '../api/client';
import { useAuth } from '../context/AuthContext';
import { consumeRedirectPath } from '../utils/authStorage';

export default function LoginPage() {
  const { isAuthenticated, login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();

  const [identifier, setIdentifier] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  if (isAuthenticated) {
    return <Navigate to="/library" replace />;
  }

  const resolveRedirectTarget = (): string => {
    const queryRedirect = new URLSearchParams(location.search).get('redirect');
    const stateFrom = (location.state as { from?: string } | null)?.from;
    const stored = consumeRedirectPath('/library');
    const candidate = queryRedirect || stateFrom || stored;
    if (!candidate || candidate.startsWith('/login')) {
      return '/library';
    }
    return candidate;
  };

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setErrorMessage(null);
    setIsSubmitting(true);

    try {
      await login(identifier, password);
      const target = resolveRedirectTarget();
      navigate(target, { replace: true });
    } catch (err) {
      if (err instanceof ApiError) {
        setErrorMessage(err.message);
      } else if (err instanceof Error && err.message) {
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Đăng nhập thất bại. Vui lòng thử lại.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const fillSampleAccount = (account: MockSampleAccount) => {
    setIdentifier(account.username);
    setPassword(account.password);
    setErrorMessage(null);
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
            Đăng nhập để truy cập Kho tài liệu kỹ thuật, phân tích dự án và hỏi đáp mã nguồn.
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
              placeholder="dev_user hoặc dev_user@local.test"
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

          {errorMessage && (
            <div className="login-error" role="alert">
              {errorMessage}
            </div>
          )}

          <button type="submit" className="login-submit" disabled={isSubmitting}>
            {isSubmitting ? 'Đang đăng nhập...' : 'Đăng nhập'}
          </button>
        </form>

        {IS_MOCK_AUTH_ENABLED && (
          <div className="login-dev-box">
            <div className="login-dev-title">Tài khoản mẫu theo vai trò (Mock / Dev):</div>
            <div className="login-dev-accounts">
              {MOCK_SAMPLE_ACCOUNTS.map((account) => (
                <div key={account.role} className="login-dev-row">
                  <div className="login-dev-info">
                    <span className="login-dev-role-pill">{account.role}</span>
                    <code className="login-dev-creds">
                      {account.username} / {account.password}
                    </code>
                  </div>
                  <button
                    type="button"
                    className="login-dev-fill"
                    onClick={() => fillSampleAccount(account)}
                    disabled={isSubmitting}
                  >
                    Điền nhanh
                  </button>
                </div>
              ))}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
