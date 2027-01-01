/**
 * Chữ ký hàm dùng chung để mở trình xem mã nguồn tại vị trí file và khoảng dòng cụ thể
 * (tương thích trực tiếp với trình xem code của Nhi).
 */
export type OpenCodeFn = (
  file_path: string,
  start_line: number,
  end_line: number
) => void;

/**
 * Một node trong bản đồ mã nguồn (code_map) trả về từ backend / Nhóm 2.1.
 */
export interface CodeMapNode {
  node_id: string;
  name: string;
  file_path: string;
  start_line: number;
  end_line: number;
  calls: string[];
}

/**
 * Một cặp thông số đặc tả kỹ thuật (key-value).
 */
export interface SpecItem {
  key: string;
  value: string;
}

/**
 * Trường specs có thể ở dạng mảng { key, value }[] (như mock-2.1)
 * hoặc object phẳng Record<string, unknown> theo thứ tự key gốc trong JSON.
 */
export type DocumentSpecs =
  | SpecItem[]
  | Record<string, string | number | boolean | null | undefined>;

/**
 * Một tài liệu kỹ thuật do hệ thống sinh ra.
 */
export interface DocumentData {
  doc_id: string;
  title: string;
  path: string;
  markdown: string;
  mermaid_diagram?: string | null;
  mermaidDiagram?: string | null;
  source_node_ids: string[];
  specs: DocumentSpecs;
}

/**
 * Tiến độ phân tích trả về từ backend (nếu có).
 */
export interface JobProgress {
  status?: string;
  percent?: number;
  progress_percent?: number | null;
  stage?: string;
  message?: string;
  elapsed_seconds?: number;
  updated_at?: string;
}

/**
 * Kết quả phân tích repository trả về từ backend.
 */
export interface JobResultData {
  job_id: string;
  status: string;
  commit_sha: string;
  repo_url?: string;
  branch?: string;
  progress?: JobProgress;
  code_map: CodeMapNode[];
  documents: DocumentData[];
}

/**
 * Chuẩn hóa tài liệu: đồng bộ `mermaidDiagram` (camelCase từ /api/docs/{docId})
 * về `mermaid_diagram` (snake_case), trả về undefined nếu null/rỗng/khoảng trắng.
 */
export function normalizeDocumentData(doc: DocumentData): DocumentData {
  const rawMermaid = doc.mermaid_diagram ?? doc.mermaidDiagram ?? '';
  const trimmedMermaid = typeof rawMermaid === 'string' ? rawMermaid.trim() : '';
  return {
    ...doc,
    mermaid_diagram: trimmedMermaid || undefined,
  };
}

/**
 * Chuẩn hóa JobResultData trả về từ API.
 */
export function normalizeJobResult(data: JobResultData): JobResultData {
  return {
    ...data,
    code_map: Array.isArray(data.code_map) ? data.code_map : [],
    documents: Array.isArray(data.documents)
      ? data.documents.map(normalizeDocumentData)
      : [],
  };
}

/**
 * Cảnh báo Doc-Drift gắn với một tài liệu cụ thể (tương thích endpoint drift-alerts).
 */
export interface DriftAlert {
  docId?: string;
  docPath?: string;
  isStale: boolean;
  reason: string;
  detectedAt?: string;
  filePath?: string;
  startLine?: number;
  endLine?: number;
}

/**
 * Tìm cảnh báo Doc-Drift đang hiệu lực (isStale) cho một tài liệu theo docId hoặc docPath.
 */
export function findDriftAlertForDoc(
  alerts: DriftAlert[],
  doc: { doc_id?: string; path?: string } | null | undefined
): DriftAlert | null {
  if (!doc || alerts.length === 0) {
    return null;
  }
  return (
    alerts.find(
      (alert) =>
        alert.isStale &&
        ((alert.docId && alert.docId === doc.doc_id) ||
          (alert.docPath && alert.docPath === doc.path))
    ) ?? null
  );
}

/**
 * Chuẩn hóa specs về mảng { key, value } mà BẮT BUỘC giữ nguyên thứ tự gốc
 * của các key trong dữ liệu JSON trả về, tuyệt đối không sắp xếp theo bảng chữ cái.
 */
export function normalizeSpecs(specs: DocumentSpecs | null | undefined): SpecItem[] {
  if (!specs) {
    return [];
  }

  if (Array.isArray(specs)) {
    return specs.map((item) => ({
      key: String(item.key),
      value: item.value == null ? '' : String(item.value),
    }));
  }

  return Object.entries(specs).map(([key, value]) => ({
    key,
    value: value == null ? '' : String(value),
  }));
}
