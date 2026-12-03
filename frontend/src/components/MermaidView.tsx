import { useEffect, useId, useMemo, useRef, useState } from 'react';
import mermaid from 'mermaid';
import type { CodeMapNode, OpenCodeFn } from '../types/docs';

export interface MermaidViewProps {
  /** Chuỗi định nghĩa sơ đồ Mermaid (flowchart, sequenceDiagram, ...) */
  diagram: string;
  /** Danh sách code_map để ánh xạ id khối trong sơ đồ sang node_id */
  codeMap?: CodeMapNode[];
  /** Hàm mở trình xem code dùng chung với chữ ký openCode(file_path, start_line, end_line) */
  openCode?: OpenCodeFn;
}

let mermaidInitialized = false;

function ensureMermaidInitialized() {
  if (mermaidInitialized) {
    return;
  }
  mermaid.initialize({
    startOnLoad: false,
    theme: 'base',
    securityLevel: 'loose',
    themeVariables: {
      fontFamily: "'Be Vietnam Pro', -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif",
      fontSize: '13px',
      primaryColor: '#eff6ff',
      primaryTextColor: '#0f172a',
      primaryBorderColor: '#93c5fd',
      lineColor: '#64748b',
      secondaryColor: '#f5f3ff',
      tertiaryColor: '#ecfdf5',
    },
    flowchart: {
      useMaxWidth: true,
      htmlLabels: true,
      curve: 'basis',
    },
  });
  mermaidInitialized = true;
}

/**
 * Trích xuất id khối gốc từ phần tử `<g>` do Mermaid render trong SVG.
 * Ví dụ: `id="flowchart-fn_server_routes_auth_post_login-0"` -> `fn_server_routes_auth_post_login`.
 */
export function extractMermaidBlockId(element: Element): string | null {
  const dataId = element.getAttribute('data-id');
  if (dataId && dataId.trim()) {
    return dataId.trim();
  }

  const rawId = element.getAttribute('id');
  if (!rawId || !rawId.trim()) {
    return null;
  }

  const cleaned = rawId
    .trim()
    .replace(/^(flowchart|state|classId|entity|node)-/, '')
    .replace(/-\d+$/, '');

  return cleaned || null;
}

/**
 * Tìm node trong code_map có `node_id` khớp chính xác với `blockId` của sơ đồ Mermaid.
 */
export function findMatchedCodeNode(
  blockId: string | null,
  codeMapById: Map<string, CodeMapNode>
): CodeMapNode | null {
  if (!blockId) {
    return null;
  }
  return codeMapById.get(blockId) ?? null;
}

/**
 * Component render sơ đồ kiến trúc/luồng xử lý bằng thư viện mermaid.
 * - Với các khối có `id` trùng `node_id` trong `codeMap`: gắn sự kiện click gọi `openCode` và hiển thị nhãn "Xem code".
 * - Với các khối có `id` kiểu `ReqReg` chưa map được với `node_id`: không gắn sự kiện click.
 */
export default function MermaidView({
  diagram,
  codeMap = [],
  openCode,
}: MermaidViewProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const rawId = useId();
  const renderId = useMemo(
    () => `mermaid-${rawId.replace(/[^a-zA-Z0-9]/g, '')}`,
    [rawId]
  );

  const [svgMarkup, setSvgMarkup] = useState<string>('');
  const [renderError, setRenderError] = useState<string | null>(null);
  const [matchedNodes, setMatchedNodes] = useState<CodeMapNode[]>([]);
  const [hoveredNode, setHoveredNode] = useState<CodeMapNode | null>(null);
  const [isExpanded, setIsExpanded] = useState<boolean>(false);

  const codeMapById = useMemo(() => {
    const map = new Map<string, CodeMapNode>();
    for (const node of codeMap) {
      map.set(node.node_id, node);
    }
    return map;
  }, [codeMap]);

  useEffect(() => {
    const trimmed = diagram.trim();
    if (!trimmed) {
      setSvgMarkup('');
      setRenderError(null);
      return;
    }

    let cancelled = false;
    ensureMermaidInitialized();

    const uniqueId = `${renderId}-${Date.now()}`;
    mermaid
      .render(uniqueId, trimmed)
      .then(({ svg }) => {
        if (!cancelled) {
          setSvgMarkup(svg);
          setRenderError(null);
        }
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          const message =
            err instanceof Error ? err.message : 'Không thể render sơ đồ Mermaid';
          setRenderError(message);
          setSvgMarkup('');
        }
      });

    return () => {
      cancelled = true;
    };
  }, [diagram, renderId]);

  useEffect(() => {
    const container = containerRef.current;
    if (!container || !svgMarkup) {
      setMatchedNodes([]);
      setHoveredNode(null);
      return;
    }

    const svgElement = container.querySelector('svg');
    if (!svgElement) {
      setMatchedNodes([]);
      return;
    }

    const nodeGroups = svgElement.querySelectorAll('g.node');
    const cleanups: Array<() => void> = [];
    const foundById = new Map<string, CodeMapNode>();

    nodeGroups.forEach((group, index) => {
      // Bo góc mềm và phối màu pastel luân phiên theo thứ tự node
      group.classList.add(`mermaid-pastel-${index % 4}`);
      const rects = group.querySelectorAll('rect');
      rects.forEach((rect) => {
        rect.setAttribute('rx', '8');
        rect.setAttribute('ry', '8');
      });

      const blockId = extractMermaidBlockId(group);
      const matched = findMatchedCodeNode(blockId, codeMapById);

      if (!matched) {
        // TODO (Tuần 3): Gắn sự kiện click cho sơ đồ có id kiểu ReqReg
        return;
      }

      foundById.set(matched.node_id, matched);
      group.classList.add('mermaid-node-clickable');
      group.setAttribute('role', 'button');
      group.setAttribute('tabindex', '0');
      group.setAttribute(
        'aria-label',
        `Xem code: ${matched.name} (${matched.file_path}:${matched.start_line}-${matched.end_line})`
      );

      let titleEl = group.querySelector<SVGTitleElement>('title');
      if (!titleEl) {
        titleEl = document.createElementNS('http://www.w3.org/2000/svg', 'title');
        group.prepend(titleEl);
      }
      titleEl.textContent = `Xem code: ${matched.file_path}:${matched.start_line}-${matched.end_line}`;

      const handleActivate = () => {
        openCode?.(matched.file_path, matched.start_line, matched.end_line);
      };

      const handleKeyDown = (event: Event) => {
        const keyEvent = event as KeyboardEvent;
        if (keyEvent.key === 'Enter' || keyEvent.key === ' ') {
          keyEvent.preventDefault();
          handleActivate();
        }
      };

      const handleEnter = () => setHoveredNode(matched);
      const handleLeave = () => {
        setHoveredNode((prev) => (prev?.node_id === matched.node_id ? null : prev));
      };

      group.addEventListener('click', handleActivate);
      group.addEventListener('keydown', handleKeyDown);
      group.addEventListener('mouseenter', handleEnter);
      group.addEventListener('focus', handleEnter);
      group.addEventListener('mouseleave', handleLeave);
      group.addEventListener('blur', handleLeave);

      cleanups.push(() => {
        group.removeEventListener('click', handleActivate);
        group.removeEventListener('keydown', handleKeyDown);
        group.removeEventListener('mouseenter', handleEnter);
        group.removeEventListener('focus', handleEnter);
        group.removeEventListener('mouseleave', handleLeave);
        group.removeEventListener('blur', handleLeave);
      });
    });

    setMatchedNodes(Array.from(foundById.values()));

    return () => {
      for (const cleanup of cleanups) {
        cleanup();
      }
    };
  }, [svgMarkup, codeMapById, openCode]);

  if (renderError) {
    return (
      <div className="mermaid-card mermaid-card--error" role="alert">
        <div className="mermaid-card-header">
          <span className="mermaid-card-title">Sơ đồ Mermaid</span>
          <span className="mermaid-status-error">Lỗi cú pháp sơ đồ</span>
        </div>
        <pre className="mermaid-error-detail">{renderError}</pre>
      </div>
    );
  }

  return (
    <section
      className={`mermaid-card${isExpanded ? ' is-expanded' : ''}`}
      aria-label="Sơ đồ Mermaid"
    >
      <div className="mermaid-card-header">
        <div className="mermaid-card-header-left">
          <span className="mermaid-card-title">Sơ đồ Mermaid</span>
          {hoveredNode ? (
            <span className="mermaid-hover-badge">
              Xem code: {hoveredNode.name} ({hoveredNode.file_path}:
              {hoveredNode.start_line}-{hoveredNode.end_line})
            </span>
          ) : matchedNodes.length > 0 ? (
            <span className="mermaid-hint">
              Bấm khối sơ đồ hoặc nút &ldquo;Xem code&rdquo; để mở mã nguồn
            </span>
          ) : (
            <span className="mermaid-hint mermaid-hint--muted">
              Sơ đồ minh họa luồng xử lý
            </span>
          )}
        </div>
        <button
          type="button"
          className="mermaid-zoom-btn"
          onClick={() => setIsExpanded((prev) => !prev)}
          aria-expanded={isExpanded}
        >
          {isExpanded ? 'Thu nhỏ' : 'Phóng to'}
        </button>
      </div>

      <div
        ref={containerRef}
        className="mermaid-svg-canvas"
        dangerouslySetInnerHTML={{ __html: svgMarkup }}
      />

      {matchedNodes.length > 0 && (
        <div className="mermaid-actions" aria-label="Các khối có thể xem code">
          {matchedNodes.map((node) => (
            <button
              key={node.node_id}
              type="button"
              className="mermaid-action-chip"
              onClick={() => openCode?.(node.file_path, node.start_line, node.end_line)}
              title={`${node.file_path}:${node.start_line}-${node.end_line}`}
            >
              <span className="mermaid-action-name">{node.name}</span>
              <span className="mermaid-action-label">Xem code</span>
            </button>
          ))}
        </div>
      )}
    </section>
  );
}
