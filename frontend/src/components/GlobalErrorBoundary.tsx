import { Component, type ErrorInfo, type ReactNode } from 'react';

export interface GlobalErrorBoundaryProps {
  children: ReactNode;
  /** Callback điều hướng về trang chủ (tùy chọn). */
  onGoHome?: () => void;
}

interface GlobalErrorBoundaryState {
  hasError: boolean;
  errorMessage: string;
}

/**
 * Khung bắt lỗi toàn giao diện (React Error Boundary):
 * Ngăn lỗi runtime ở một component làm trắng cả trang, hiển thị màn hình fallback gọn gàng
 * kèm nút Tải lại trang hoặc Quay về trang chủ.
 */
export default class GlobalErrorBoundary extends Component<
  GlobalErrorBoundaryProps,
  GlobalErrorBoundaryState
> {
  state: GlobalErrorBoundaryState = {
    hasError: false,
    errorMessage: '',
  };

  static getDerivedStateFromError(error: Error): GlobalErrorBoundaryState {
    return {
      hasError: true,
      errorMessage: error?.message || 'Lỗi hiển thị không xác định.',
    };
  }

  componentDidCatch(error: Error, errorInfo: ErrorInfo): void {
    // Ghi log phục vụ chẩn đoán mà không làm sập luồng render fallback
    console.error('[GlobalErrorBoundary]', error, errorInfo);
  }

  private handleReload = (): void => {
    if (typeof window !== 'undefined') {
      window.location.reload();
    }
  };

  private handleGoHome = (): void => {
    this.setState({ hasError: false, errorMessage: '' });
    if (this.props.onGoHome) {
      this.props.onGoHome();
      return;
    }
    if (typeof window !== 'undefined') {
      window.location.assign('/library');
    }
  };

  render(): ReactNode {
    if (this.state.hasError) {
      return (
        <div className="global-error-boundary" role="alert">
          <section className="global-error-boundary__card" aria-labelledby="error-boundary-title">
            <div className="global-error-boundary__badge">Sự cố hiển thị giao diện</div>
            <h1 id="error-boundary-title" className="global-error-boundary__title">
              Rất tiếc, màn hình này vừa gặp lỗi
            </h1>
            <p className="global-error-boundary__desc">
              Hệ thống đã chặn lỗi kịp thời để không làm gián đoạn toàn bộ ứng dụng. Bạn có thể tải
              lại trang hoặc quay về trang chủ.
            </p>
            {this.state.errorMessage && (
              <pre className="global-error-boundary__detail">{this.state.errorMessage}</pre>
            )}
            <div className="global-error-boundary__actions">
              <button
                type="button"
                className="global-error-boundary__btn global-error-boundary__btn--primary"
                onClick={this.handleReload}
              >
                Tải lại trang
              </button>
              <button
                type="button"
                className="global-error-boundary__btn"
                onClick={this.handleGoHome}
              >
                Quay về trang chủ
              </button>
            </div>
          </section>
        </div>
      );
    }

    return this.props.children;
  }
}
