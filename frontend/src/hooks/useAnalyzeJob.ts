import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, analyzeViaBackend, fetchJob } from '../api/client';
import { useOptionalAnalyzeContext } from '../context/AnalyzeContext';
import type { JobProgress, JobResultData } from '../types/docs';
import { normalizeJobResult } from '../types/docs';

export type AnalyzePhase = 'idle' | 'processing' | 'done' | 'error';

export interface AnalyzeState {
  phase: AnalyzePhase;
  jobId?: string;
  repoUrl?: string;
  branch?: string;
  progress?: JobProgress;
  result?: JobResultData;
  error?: unknown;
  /** Giữ tương thích type với giao diện HomePage */
  usingMock: boolean;
}

function extractJobErrorMessage(errField: unknown): string {
  if (typeof errField === 'string') {
    return errField;
  }
  if (errField && typeof errField === 'object' && 'message' in errField) {
    const msg = (errField as { message?: unknown }).message;
    if (typeof msg === 'string') {
      return msg;
    }
  }
  return '';
}

const POLL_INTERVAL_MS = 1500;
const MAX_WAIT_MS = 120_000;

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

/**
 * Hook điều phối vòng đời một job phân tích: gửi yêu cầu, hỏi trạng thái định kỳ,
 * hủy khi người dùng bấm Hủy hoặc rời trang. Có fallback sang dữ liệu mẫu.
 */
export function useAnalyzeJob() {
  const shared = useOptionalAnalyzeContext();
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
        const result = normalizeJobResult(analyzed as JobResultData);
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
      if (analyzed.status === 'failed' || analyzed.status === 'error') {
        throw new ApiError('job_failed', extractJobErrorMessage(analyzed.error));
      }

      setState({
        phase: 'processing',
        jobId: analyzed.job_id,
        repoUrl,
        branch,
        progress: analyzed.progress,
        usingMock: false,
      });

      const deadline = Date.now() + MAX_WAIT_MS;
      for (;;) {
        const job = await fetchJob(analyzed.job_id, signal);

        if (job.status === 'done') {
          const result = normalizeJobResult(job as JobResultData);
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
          throw new ApiError('job_failed', extractJobErrorMessage(job.error));
        }
        if (job.progress) {
          setState((prev) => ({
            ...prev,
            progress: job.progress,
          }));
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
      setState({ phase: 'error', repoUrl, branch, error: err, usingMock: false });
    }
  }, []);

  if (shared) {
    return {
      state: shared.state,
      start: shared.start,
      cancel: shared.cancel,
      reset: shared.reset,
    };
  }

  return { state, start, cancel, reset };
}
