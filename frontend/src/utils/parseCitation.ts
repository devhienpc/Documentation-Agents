export interface ParsedCitation {
  filePath: string;
  startLine: number;
  endLine: number;
}

/**
 * Parse chuỗi trích dẫn dạng `[server/routes/auth.js:9-11]` thành `{ filePath, startLine, endLine }`.
 * Hỗ trợ có hoặc không có ngoặc vuông bao quanh.
 *
 * @param raw Chuỗi trích dẫn cần parse
 * @returns Đối tượng ParsedCitation hoặc null nếu không đúng định dạng
 */
export function parseCitation(raw: string): ParsedCitation | null {
  const trimmed = raw.trim();
  const match = /^\[?([^:\]]+):(\d+)-(\d+)\]?$/.exec(trimmed);
  if (!match) {
    return null;
  }

  const filePath = match[1].trim();
  const startLine = Number.parseInt(match[2], 10);
  const endLine = Number.parseInt(match[3], 10);

  if (!filePath || Number.isNaN(startLine) || Number.isNaN(endLine)) {
    return null;
  }

  return { filePath, startLine, endLine };
}
