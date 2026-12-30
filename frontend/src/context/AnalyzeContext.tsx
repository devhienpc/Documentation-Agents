import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { ApiError, analyzeViaBackend, fetchJob } from '../api/client';
import type { AnalyzeState } from '../hooks/useAnalyzeJob';
import { normalizeJobResult, type JobResultData } from '../types/docs';
import { createJobFailedError } from '../utils/analysisProgress';

const POLL_INTERVAL_MS = 1500;
const MAX_WAIT_MS = 120_000;
const STORAGE_KEY = 'docs_portal_analyze_session_v1';

const INITIAL_STATE: AnalyzeState = { phase: 'idle', usingMock: false };

interface StoredSession {
  repoUrlInput?: string;
  branchInput?: string;
  selectedDocId?: string;
  state?: AnalyzeState;
}

function loadStoredSession(): StoredSession | null {
  if (typeof window === 'undefined') {
    return null;
  }
  try {
    const raw = window.sessionStorage.getItem(STORAGE_KEY);
    if (!raw) {
      return null;
    }
    const parsed = JSON.parse(raw) as StoredSession;
    // Nếu trước đó tab bị reload giữa chừng khi đang processing thì đưa về idle an toàn
    if (parsed.state?.phase === 'processing') {
      parsed.state = INITIAL_STATE;
    }
    return parsed;
  } catch {
    return null;
  }
}

function saveStoredSession(session: StoredSession): void {
  if (typeof window === 'undefined') {
    return;
  }
  try {
    window.sessionStorage.setItem(STORAGE_KEY, JSON.stringify(session));
  } catch {
    // Bỏ qua nếu dữ liệu vượt hạn mức sessionStorage của trình duyệt
  }
}

function clearStoredSession(): void {
  if (typeof window === 'undefined') {
    return;
  }
  try {
    window.sessionStorage.removeItem(STORAGE_KEY);
  } catch {
    // Bỏ qua lỗi truy cập storage
  }
}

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

export interface AnalyzeContextValue {
  state: AnalyzeState;
  repoUrlInput: string;
  setRepoUrlInput: (value: string) => void;
  branchInput: string;
  setBranchInput: (value: string) => void;
  selectedDocId: string;
  setSelectedDocId: (docId: string) => void;
  start: (repoUrl: string, branch: string) => Promise<void>;
  cancel: () => void;
  reset: () => void;
  setExternalResult: (result: JobResultData) => void;
}

const AnalyzeContext = createContext<AnalyzeContextValue | null>(null);

/**
 * Provider cấp toàn ứng dụng giữ trạng thái phân tích và tài liệu đã nạp
 * không bị mất hay bị hủy (abort) khi người dùng chuyển qua lại giữa các tab.
 */
export function AnalyzeProvider({ children }: { children: ReactNode }) {
  const initialStored = useMemo(() => loadStoredSession(), []);

  const [state, setState] = useState<AnalyzeState>(initialStored?.state ?? INITIAL_STATE);
  const [repoUrlInput, setRepoUrlInput] = useState<string>(initialStored?.repoUrlInput ?? '');
  const [branchInput, setBranchInput] = useState<string>(initialStored?.branchInput ?? 'main');
  const [selectedDocId, setSelectedDocId] = useState<string>(
    initialStored?.selectedDocId ?? initialStored?.state?.result?.documents?.[0]?.doc_id ?? ''
  );

  const controllerRef = useRef<AbortController | null>(null);

  useEffect(() => () => controllerRef.current?.abort(), []);

  useEffect(() => {
    if (state.phase === 'processing') {
      return;
    }
    saveStoredSession({
      repoUrlInput,
      branchInput,
      selectedDocId,
      state: state.phase === 'done' ? state : INITIAL_STATE,
    });
  }, [repoUrlInput, branchInput, selectedDocId, state]);

  const cancel = useCallback(() => {
    controllerRef.current?.abort();
    controllerRef.current = null;
    setState(INITIAL_STATE);
  }, []);

  const reset = useCallback(() => {
    controllerRef.current?.abort();
    controllerRef.current = null;
    setState(INITIAL_STATE);
    setSelectedDocId('');
    clearStoredSession();
  }, []);

  const setExternalResult = useCallback((result: JobResultData) => {
    if (!result || !Array.isArray(result.documents) || result.documents.length === 0) {
      return;
    }
    setState((prev) => {
      if (prev.phase === 'done' && prev.result?.job_id === result.job_id && prev.result?.commit_sha === result.commit_sha) {
        return prev;
      }
      return {
        phase: 'done',
        jobId: result.job_id,
        repoUrl: result.repo_url ?? prev.repoUrl,
        branch: result.branch ?? prev.branch,
        result,
        usingMock: false,
      };
    });
    setSelectedDocId((prev) =>
      result.documents.some((d) => d.doc_id === prev) ? prev : (result.documents[0]?.doc_id ?? '')
    );
  }, []);

  const start = useCallback(async (repoUrl: string, branch: string) => {
    controllerRef.current?.abort();
    const controller = new AbortController();
    controllerRef.current = controller;
    const { signal } = controller;

    setRepoUrlInput(repoUrl);
    setBranchInput(branch);
    setState({ phase: 'processing', repoUrl, branch, usingMock: false });

    try {
      const analyzed = await analyzeViaBackend(repoUrl, branch, signal);
      const returnedProjectId =
        analyzed.project_id !== undefined && analyzed.project_id !== null
          ? String(analyzed.project_id)
          : undefined;
      if (analyzed.status === 'done' || analyzed.status === 'ready' || analyzed.status === 'READY') {
        const normalized = normalizeJobResult(analyzed as JobResultData);
        const result: JobResultData = {
          ...normalized,
          repo_url: normalized.repo_url ?? repoUrl,
          branch: normalized.branch ?? branch,
        };
        setState({
          phase: 'done',
          projectId: returnedProjectId,
          jobId: analyzed.job_id,
          repoUrl,
          branch,
          result,
          usingMock: false,
        });
        setSelectedDocId(result.documents?.[0]?.doc_id ?? '');
        return;
      }
      if (analyzed.status === 'failed' || analyzed.status === 'error') {
        throw createJobFailedError(analyzed.error);
      }

      setState({
        phase: 'processing',
        projectId: returnedProjectId,
        jobId: analyzed.job_id,
        repoUrl,
        branch,
        progress: analyzed.progress,
        usingMock: false,
      });

      // Nếu backend đã trả về project_id ở chế độ bất đồng bộ, trang /analyze/:projectId sẽ đảm nhận polling
      if (returnedProjectId) {
        return;
      }

      const deadline = Date.now() + MAX_WAIT_MS;
      for (;;) {
        const job = await fetchJob(analyzed.job_id, signal);

        if (job.status === 'done') {
          const normalized = normalizeJobResult(job as JobResultData);
          const result: JobResultData = {
            ...normalized,
            repo_url: normalized.repo_url ?? repoUrl,
            branch: normalized.branch ?? branch,
          };
          setState({
            phase: 'done',
            jobId: job.job_id,
            repoUrl,
            branch,
            result,
            usingMock: false,
          });
          setSelectedDocId(result.documents?.[0]?.doc_id ?? '');
          return;
        }
        if (job.status === 'failed' || job.status === 'error') {
          throw createJobFailedError(job.error);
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

  const value = useMemo<AnalyzeContextValue>(
    () => ({
      state,
      repoUrlInput,
      setRepoUrlInput,
      branchInput,
      setBranchInput,
      selectedDocId,
      setSelectedDocId,
      start,
      cancel,
      reset,
      setExternalResult,
    }),
    [state, repoUrlInput, branchInput, selectedDocId, start, cancel, reset, setExternalResult]
  );

  return <AnalyzeContext.Provider value={value}>{children}</AnalyzeContext.Provider>;
}

export function useOptionalAnalyzeContext(): AnalyzeContextValue | null {
  return useContext(AnalyzeContext);
}
