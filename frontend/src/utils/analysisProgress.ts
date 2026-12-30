import { ApiError } from '../api/client';
import type { JobProgress } from '../types/docs';

export interface AnalysisStageStep {
  key: string;
  label: string;
}

/**
 * 9 giai đoạn phân tích hiển thị bằng tiếng Việt theo thứ tự pipeline.
 */
export const ANALYSIS_STAGES: readonly AnalysisStageStep[] = [
  { key: 'queued', label: 'Chờ trong hàng đợi' },
  { key: 'cloning', label: 'Tải mã nguồn' },
  { key: 'parsing', label: 'Phân tích cú pháp' },
  { key: 'generating_docs', label: 'Sinh tài liệu' },
  { key: 'generating_overview', label: 'Tổng hợp tổng quan' },
  { key: 'saving', label: 'Lưu kết quả' },
  { key: 'fetching_source', label: 'Tải mã gốc' },
  { key: 'ingesting', label: 'Nạp dữ liệu' },
  { key: 'indexing', label: 'Lập chỉ mục' },
] as const;

const STAGE_ALIAS_MAP: Record<string, string> = {
  queued: 'queued',
  queue: 'queued',
  pending: 'queued',
  cloning: 'cloning',
  clone: 'cloning',
  parsing: 'parsing',
  parse: 'parsing',
  ast_parsing: 'parsing',
  generating_docs: 'generating_docs',
  generate_docs: 'generating_docs',
  generating_overview: 'generating_overview',
  generate_overview: 'generating_overview',
  overview: 'generating_overview',
  saving: 'saving',
  save: 'saving',
  fetching_source: 'fetching_source',
  fetch_source: 'fetching_source',
  downloading_source: 'fetching_source',
  syncing_source: 'fetching_source',
  source_sync: 'fetching_source',
  fetching_code: 'fetching_source',
  ingesting: 'ingesting',
  ingest: 'ingesting',
  loading_data: 'ingesting',
  saving_db: 'ingesting',
  indexing: 'indexing',
  index: 'indexing',
  embedding: 'indexing',
  qdrant_indexing: 'indexing',
};

const STAGE_LABEL_BY_KEY = new Map<string, string>(
  ANALYSIS_STAGES.map((step) => [step.key, step.label])
);

export function normalizeStageKey(stage?: string | null): string | null {
  if (!stage || !stage.trim()) {
    return null;
  }
  const normalized = stage.trim().toLowerCase().replace(/[\s-]+/g, '_');
  return STAGE_ALIAS_MAP[normalized] ?? normalized;
}

export function formatAnalysisStage(stage?: string | null): string {
  const key = normalizeStageKey(stage);
  if (!key) {
    return 'Đang phân tích...';
  }
  return STAGE_LABEL_BY_KEY.get(key) ?? stage!.trim();
}

export function getAnalysisStageIndex(stage?: string | null): number {
  const key = normalizeStageKey(stage);
  if (!key) {
    return -1;
  }
  return ANALYSIS_STAGES.findIndex((step) => step.key === key);
}

export function isAnalyzingStatus(status?: string | null): boolean {
  if (!status) {
    return false;
  }
  const s = status.trim().toLowerCase();
  return (
    s === 'analyzing' ||
    s === 'processing' ||
    s === 'queued' ||
    s === 'pending' ||
    s === 'running' ||
    s === 'in_progress' ||
    s === 'indexing' ||
    s === 'ingesting'
  );
}

export function isCompletedStatus(status?: string | null): boolean {
  if (!status) {
    return false;
  }
  const s = status.trim().toLowerCase();
  return s === 'done' || s === 'ready' || s === 'completed' || s === 'success';
}

export function isFailedStatus(status?: string | null): boolean {
  if (!status) {
    return false;
  }
  const s = status.trim().toLowerCase();
  return s === 'failed' || s === 'error';
}

export function formatElapsedDuration(totalSeconds: number): string {
  const safe = Math.max(0, Math.floor(totalSeconds));
  if (safe < 60) {
    return `${safe} giây`;
  }
  const mins = Math.floor(safe / 60);
  const secs = safe % 60;
  return `${mins} phút ${String(secs).padStart(2, '0')} giây`;
}

/**
 * Chuẩn hóa đối tượng progress từ API; trả về undefined nếu không có dữ liệu progress hợp lệ
 * để UI hiển thị thanh indeterminate thay vì 0%.
 */
export function normalizeProgress(raw: unknown): JobProgress | undefined {
  if (!raw || typeof raw !== 'object') {
    return undefined;
  }
  const obj = raw as Record<string, unknown>;
  const nested =
    obj.progress && typeof obj.progress === 'object'
      ? (obj.progress as Record<string, unknown>)
      : obj;

  const rawPercent =
    nested.percent ?? nested.progress_percent ?? nested.progressPercent;
  const percent =
    typeof rawPercent === 'number' && Number.isFinite(rawPercent)
      ? Math.min(100, Math.max(0, Math.round(rawPercent)))
      : undefined;

  const rawStage = nested.stage ?? nested.current_stage ?? nested.currentStage;
  const stage = typeof rawStage === 'string' && rawStage.trim() ? rawStage.trim() : undefined;

  const rawMessage = nested.message ?? nested.progress_message ?? nested.progressMessage;
  const message =
    typeof rawMessage === 'string' && rawMessage.trim() ? rawMessage.trim() : undefined;

  const rawElapsed = nested.elapsed_seconds ?? nested.elapsedSeconds;
  const elapsed_seconds =
    typeof rawElapsed === 'number' && Number.isFinite(rawElapsed) && rawElapsed >= 0
      ? Math.floor(rawElapsed)
      : undefined;

  if (
    percent === undefined &&
    stage === undefined &&
    message === undefined &&
    elapsed_seconds === undefined
  ) {
    return undefined;
  }

  return { percent, stage, message, elapsed_seconds };
}

/**
 * Trích xuất chuỗi thông báo lỗi từ trường `error` của job (string hoặc `{ message }`).
 */
export function extractJobErrorMessage(errField: unknown, fallback = ''): string {
  if (typeof errField === 'string' && errField.trim()) {
    return errField.trim();
  }
  if (errField && typeof errField === 'object' && 'message' in errField) {
    const msg = (errField as { message?: unknown }).message;
    if (typeof msg === 'string' && msg.trim()) {
      return msg.trim();
    }
  }
  return fallback;
}

/**
 * Tạo ApiError chuẩn với kind `job_failed` dùng chung cho các hook/trang theo dõi phân tích.
 */
export function createJobFailedError(errField: unknown, fallback = ''): ApiError {
  return new ApiError('job_failed', extractJobErrorMessage(errField, fallback));
}
