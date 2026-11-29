const BASE_URL = import.meta.env.VITE_API_URL || 'http://localhost:8080';

/**
 * Hàm fetch dùng chung để gọi REST API tới backend Spring Boot.
 *
 * @param path Đường dẫn endpoint (ví dụ: '/api/health')
 * @param options Tùy chọn RequestInit của fetch
 * @returns Dữ liệu JSON đã được parse
 */
export async function apiFetch<T>(path: string, options: RequestInit = {}): Promise<T> {
  const url = `${BASE_URL}${path}`;
  const response = await fetch(url, {
    ...options,
    headers: {
      'Content-Type': 'application/json',
      ...options.headers,
    },
  });

  if (!response.ok) {
    throw new Error(`API error ${response.status}: ${response.statusText}`);
  }

  return response.json() as Promise<T>;
}
