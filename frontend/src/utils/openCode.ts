export interface OpenCodeOptions {
  projectId?: string;
}

export type OpenCodeHandler = (
  filePath: string,
  startLine: number,
  endLine: number,
  options?: OpenCodeOptions
) => void | Promise<void>;

let activeHandler: OpenCodeHandler | null = null;

/**
 * Đăng ký handler toàn cục cho CodeViewerProvider.
 */
export function registerOpenCodeHandler(handler: OpenCodeHandler | null): void {
  activeHandler = handler;
}

/**
 * Hàm dùng chung để mở trình xem code tại đúng file và khoảng dòng [start_line..end_line].
 * Có thể gọi trực tiếp từ MarkdownView, ChatBox hoặc bất kỳ component nào.
 */
export async function openCode(
  file_path: string,
  start_line: number,
  end_line: number = start_line,
  options?: OpenCodeOptions
): Promise<void> {
  if (!file_path.trim()) {
    return;
  }

  if (!activeHandler) {
    console.warn('openCode được gọi nhưng chưa có CodeViewerProvider nào được gắn.', {
      file_path,
      start_line,
      end_line,
    });
    return;
  }

  await activeHandler(file_path, start_line, end_line, options);
}
