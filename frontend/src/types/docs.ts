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
  mermaid_diagram?: string;
  source_node_ids: string[];
  specs: DocumentSpecs;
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
  code_map: CodeMapNode[];
  documents: DocumentData[];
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
