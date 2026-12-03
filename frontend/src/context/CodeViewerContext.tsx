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
import { fetchCodeSnippet } from '../api/codeApi';
import {
  openCode as dispatchOpenCode,
  registerOpenCodeHandler,
  type OpenCodeOptions,
} from '../utils/openCode';

export interface CodeViewerState {
  isOpen: boolean;
  filePath: string;
  code: string;
  startLine: number;
  endLine: number;
  baseLine: number;
  isLoading: boolean;
  error: string | null;
  source?: 'api' | 'mock';
  fallbackReason?: string;
  requestId: number;
}

export interface CodeViewerContextValue {
  state: CodeViewerState;
  openCode: (
    filePath: string,
    startLine: number,
    endLine?: number,
    options?: OpenCodeOptions
  ) => Promise<void>;
  closeCode: () => void;
}

const INITIAL_STATE: CodeViewerState = {
  isOpen: false,
  filePath: '',
  code: '',
  startLine: 1,
  endLine: 1,
  baseLine: 1,
  isLoading: false,
  error: null,
  requestId: 0,
};

const CodeViewerContext = createContext<CodeViewerContextValue | null>(null);

export function CodeViewerProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<CodeViewerState>(INITIAL_STATE);
  const abortRef = useRef<AbortController | null>(null);
  const requestCounterRef = useRef(0);

  const handleOpenCode = useCallback(
    async (
      filePath: string,
      startLine: number,
      endLine: number = startLine,
      options?: OpenCodeOptions
    ) => {
      abortRef.current?.abort();
      const controller = new AbortController();
      abortRef.current = controller;

      const nextRequestId = ++requestCounterRef.current;
      const safeStart = Math.max(1, startLine);
      const safeEnd = Math.max(safeStart, endLine);

      setState((prev) => ({
        ...prev,
        isOpen: true,
        filePath,
        startLine: safeStart,
        endLine: safeEnd,
        isLoading: true,
        error: null,
        requestId: nextRequestId,
      }));

      try {
        const result = await fetchCodeSnippet({
          filePath,
          startLine: safeStart,
          endLine: safeEnd,
          projectId: options?.projectId,
          signal: controller.signal,
        });

        if (requestCounterRef.current !== nextRequestId) {
          return;
        }

        setState({
          isOpen: true,
          filePath: result.filePath,
          code: result.code,
          startLine: result.startLine,
          endLine: result.endLine,
          baseLine: result.baseLine,
          isLoading: false,
          error: null,
          source: result.source,
          fallbackReason: result.fallbackReason,
          requestId: nextRequestId,
        });
      } catch (err) {
        if (err instanceof DOMException && err.name === 'AbortError') {
          return;
        }
        if (requestCounterRef.current !== nextRequestId) {
          return;
        }

        setState((prev) => ({
          ...prev,
          isOpen: true,
          code: '',
          isLoading: false,
          error: err instanceof Error ? err.message : 'Không thể tải mã nguồn.',
          source: undefined,
          fallbackReason: undefined,
        }));
      }
    },
    []
  );

  const closeCode = useCallback(() => {
    abortRef.current?.abort();
    setState((prev) => ({
      ...INITIAL_STATE,
      requestId: prev.requestId,
    }));
  }, []);

  useEffect(() => {
    registerOpenCodeHandler(handleOpenCode);
    return () => {
      abortRef.current?.abort();
      registerOpenCodeHandler(null);
    };
  }, [handleOpenCode]);

  const value = useMemo<CodeViewerContextValue>(
    () => ({
      state,
      openCode: dispatchOpenCode,
      closeCode,
    }),
    [state, closeCode]
  );

  return <CodeViewerContext.Provider value={value}>{children}</CodeViewerContext.Provider>;
}

export function useCodeViewer(): CodeViewerContextValue {
  const ctx = useContext(CodeViewerContext);
  if (!ctx) {
    throw new Error('useCodeViewer phải được dùng bên trong CodeViewerProvider.');
  }
  return ctx;
}
