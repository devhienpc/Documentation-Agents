import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, analyzeViaBackend, fetchJob } from '../api/client';
import { MOCK_JOB_RESULT } from '../data/mockDocsData';
import type { JobResultData } from '../types/docs';

export type AnalyzePhase = 'idle' | 'processing' | 'done' | 'error';

export interface AnalyzeState {
  phase: AnalyzePhase;
  jobId?: string;
  repoUrl?: string;
  branch?: string;
  result?: JobResultData;
  error?: unknown;
  /** true khi máy chủ 2.1 không chạy hoặc đang mô phỏng cục bộ */
  usingMock: boolean;
}

const POLL_INTERVAL_MS = 1500;
const MAX_WAIT_MS = 120_000;
const MOCK_DELAY_MS = 2500;

const INITIAL_STATE: AnalyzeState = { phase: 'idle', usingMock: false };

function sleep(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(resolve, ms);
    signal.addEventListener(
      'abort',
      () => {
        clearTimeout(timer);
        reject(new ApiError('aborted', 'Đã hủy yêu cầu.'));
      },
      { once: true }
    );
  });
}

/** Lỗi cho phép chuyển sang dữ liệu mẫu: máy chủ chưa chạy hoặc chưa có endpoint. */
function canFallbackToMock(err: unknown): boolean {
  return err instanceof ApiError && (err.kind === 'network' || err.kind === 'not_found');
}

/**
 * Hook điều phối vòng đời một job phân tích: gửi yêu cầu, hỏi trạng thái định kỳ,
 * hủy khi người dùng bấm Hủy hoặc rời trang. Có fallback sang dữ liệu mẫu.
 */
export function useAnalyzeJob() {
  const [state, setState] = useState<AnalyzeState>(INITIAL_STATE);
  const controllerRef = useRef<AbortController | null>(null);

  useEffect(() => () => controllerRef.current?.abort(), []);

  const cancel = useCallback(() => {
    controllerRef.current?.abort();
    controllerRef.current = null;
    setState(INITIAL_STATE);
  }, []);

  const reset = useCallback(() => setState(INITIAL_STATE), []);

  const start = useCallback(async (repoUrl: string, branch: string) => {
    controllerRef.current?.abort();
    const controller = new AbortController();
    controllerRef.current = controller;
    const { signal } = controller;

    setState({ phase: 'processing', repoUrl, branch, usingMock: false });

    try {
      const analyzed = await analyzeViaBackend(repoUrl, branch, signal);
      if (analyzed.status === 'done') {
        const result = analyzed as JobResultData;
        setState({
          phase: 'done',
          jobId: analyzed.job_id,
          repoUrl,
          branch,
          result,
          usingMock: false,
        });
        return;
      }

      setState({
        phase: 'processing',
        jobId: analyzed.job_id,
        repoUrl,
        branch,
        usingMock: false,
      });

      const deadline = Date.now() + MAX_WAIT_MS;
      for (;;) {
        const job = await fetchJob(analyzed.job_id, signal);

        if (job.status === 'done') {
          const result = job as JobResultData;
          setState({
            phase: 'done',
            jobId: job.job_id,
            repoUrl,
            branch,
            result,
            usingMock: false,
          });
          return;
        }
        if (job.status === 'failed' || job.status === 'error') {
          throw new ApiError('job_failed', job.error ?? '');
        }
        if (Date.now() > deadline) {
          throw new ApiError('timeout', 'Quá thời gian chờ.');
        }
        await sleep(POLL_INTERVAL_MS, signal);
      }
    } catch (err) {
      if (signal.aborted) {
        return;
      }
      if (canFallbackToMock(err)) {
        try {
          setState({
            phase: 'processing',
            jobId: MOCK_JOB_RESULT.job_id,
            repoUrl,
            branch,
            usingMock: true,
          });
          await sleep(MOCK_DELAY_MS, signal);
          setState({
            phase: 'done',
            jobId: MOCK_JOB_RESULT.job_id,
            repoUrl,
            branch,
            result: MOCK_JOB_RESULT,
            usingMock: true,
          });
        } catch {
          // đã hủy trong lúc chờ dữ liệu mẫu
        }
        return;
      }
      setState({ phase: 'error', repoUrl, branch, error: err, usingMock: false });
    }
  }, []);

  return { state, start, cancel, reset };
}
