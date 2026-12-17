import { useState, type FormEvent } from 'react';
import { Link, Navigate, useNavigate } from 'react-router-dom';
import { ApiError, registerRequest } from '../api/client';
import { useAuth } from '../context/AuthContext';

function EyeIcon({ visible }: { visible: boolean }) {
  if (visible) {
    return (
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
    );
  }
  return (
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
  );
}

/**
 * Trang đăng ký tài khoản (/register): mọi tài khoản mới đều được gán vai trò mặc định VIEWER.
 */
export default function RegisterPage() {
  const navigate = useNavigate();
  const { isAuthenticated } = useAuth();

  const [fullName, setFullName] = useState<string>('');
  const [identifier, setIdentifier] = useState<string>('');
  const [password, setPassword] = useState<string>('');
  const [confirmPassword, setConfirmPassword] = useState<string>('');
  const [showPassword, setShowPassword] = useState<boolean>(false);
  const [showConfirmPassword, setShowConfirmPassword] = useState<boolean>(false);
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  if (isAuthenticated) {
    return <Navigate to="/library" replace />;
  }

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    setErrorMessage(null);

    const trimmedName = fullName.trim();
    const trimmedId = identifier.trim();
    const trimmedPass = password.trim();
    const trimmedConfirm = confirmPassword.trim();

    if (!trimmedName || !trimmedId || !trimmedPass || !trimmedConfirm) {
      setErrorMessage('Vui lòng điền đầy đủ họ tên, email/tên đăng nhập và mật khẩu.');
      return;
    }

    if (trimmedPass !== trimmedConfirm) {
      setErrorMessage('Mật khẩu xác nhận không khớp.');
      return;
    }

    setIsSubmitting(true);
    try {
      await registerRequest(trimmedName, trimmedId, trimmedPass);
      navigate('/login', {
        replace: true,
        state: {
          registeredMessage: 'Đăng ký thành công! Vui lòng đăng nhập với tài khoản vừa tạo.',
          prefillIdentifier: trimmedId,
        },
      });
    } catch (err) {
      if (err instanceof ApiError) {
        setErrorMessage(err.message);
      } else if (err instanceof Error) {
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Đăng ký thất bại. Vui lòng thử lại.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <div className="login-page">
      <div className="login-card" role="region" aria-labelledby="register-heading">
        <div className="login-card-head">
          <span className="login-brand">Docs Portal</span>
          <h1 id="register-heading" className="login-title">
            Đăng ký tài khoản
          </h1>
          <p className="login-subtitle">
            Tạo tài khoản mới để xem tài liệu kỹ thuật và tra cứu mã nguồn.
          </p>
        </div>

        <form className="login-form" onSubmit={handleSubmit} noValidate>
          <div className="login-field">
            <label htmlFor="register-fullname" className="login-label">
              Họ và tên
            </label>
            <input
              id="register-fullname"
              type="text"
              className="login-input"
              placeholder="Nguyễn Văn A"
              autoComplete="name"
              value={fullName}
              onChange={(e) => setFullName(e.target.value)}
              disabled={isSubmitting}
            />
          </div>

          <div className="login-field">
            <label htmlFor="register-identifier" className="login-label">
              Email hoặc tên đăng nhập
            </label>
            <input
              id="register-identifier"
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
            <label htmlFor="register-password" className="login-label">
              Mật khẩu
            </label>
            <div className="login-password-wrap">
              <input
                id="register-password"
                type={showPassword ? 'text' : 'password'}
                className="login-input login-input--password"
                placeholder="Nhập mật khẩu"
                autoComplete="new-password"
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
                <EyeIcon visible={showPassword} />
              </button>
            </div>
          </div>

          <div className="login-field">
            <label htmlFor="register-confirm-password" className="login-label">
              Xác nhận mật khẩu
            </label>
            <div className="login-password-wrap">
              <input
                id="register-confirm-password"
                type={showConfirmPassword ? 'text' : 'password'}
                className="login-input login-input--password"
                placeholder="Nhập lại mật khẩu"
                autoComplete="new-password"
                value={confirmPassword}
                onChange={(e) => setConfirmPassword(e.target.value)}
                disabled={isSubmitting}
              />
              <button
                type="button"
                className="login-password-toggle"
                onClick={() => setShowConfirmPassword((prev) => !prev)}
                aria-label={showConfirmPassword ? 'Ẩn mật khẩu xác nhận' : 'Hiện mật khẩu xác nhận'}
                title={showConfirmPassword ? 'Ẩn mật khẩu xác nhận' : 'Hiện mật khẩu xác nhận'}
                disabled={isSubmitting}
              >
                <EyeIcon visible={showConfirmPassword} />
              </button>
            </div>
          </div>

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
            {isSubmitting ? 'Đang đăng ký...' : 'Đăng ký'}
          </button>
        </form>

        <p className="login-switch">
          Đã có tài khoản?{' '}
          <Link to="/login" className="login-switch-link">
            Đăng nhập
          </Link>
        </p>
      </div>
    </div>
  );
}
