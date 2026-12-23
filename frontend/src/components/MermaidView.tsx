import { memo, useEffect, useId, useMemo, useRef, useState } from 'react';
import mermaid from 'mermaid';
import type { CodeMapNode, OpenCodeFn } from '../types/docs';

export interface MermaidViewProps {
  /** Chuỗi định nghĩa sơ đồ Mermaid (flowchart, sequenceDiagram, ...) */
  diagram: string;
  /** Danh sách code_map để ánh xạ id khối trong sơ đồ sang node_id */
  codeMap?: CodeMapNode[];
  /** Hàm mở trình xem code dùng chung với chữ ký onOpenCode(file_path, start_line, end_line) */
  onOpenCode?: OpenCodeFn;
}

let mermaidInitialized = false;

function ensureMermaidInitialized() {
  if (mermaidInitialized) {
    return;
  }
  mermaid.initialize({
    startOnLoad: false,
    theme: 'base',
    securityLevel: 'strict',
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
 * Mermaid sinh id dạng `flowchart-<NODE_ID>-<số>`, ví dụ
 * `flowchart-fn_server_routes_auth_post_login-0` -> `fn_server_routes_auth_post_login`.
 */
export function extractMermaidBlockId(element: Element): string | null {
  const dataId = element.getAttribute('data-id');
  if (dataId && dataId.trim()) {
    return dataId.trim();
  }

  const rawId = element.getAttribute('id');
  if (rawId && rawId.trim()) {
    const cleaned = rawId
      .trim()
      .replace(/^(flowchart|state|classId|entity|node)-/, '')
      .replace(/-\d+$/, '');
    if (cleaned) {
      return cleaned;
    }
  }

  const actorRectName = element.querySelector?.('rect.actor')?.getAttribute('name');
  if (actorRectName && actorRectName.trim()) {
    return actorRectName.trim();
  }

  const groupName = element.getAttribute('name');
  if (groupName && groupName.trim()) {
    return groupName.trim();
  }

  return null;
}

/**
 * Trích xuất tên hiển thị của actor/node trong SVG (hỗ trợ sequenceDiagram và flowchart).
 */
export function extractMermaidActorName(element: Element): string | null {
  const actorText = element.querySelector?.('text.actor')?.textContent?.trim();
  if (actorText) {
    return actorText;
  }

  const actorRectName = element.querySelector?.('rect.actor')?.getAttribute('name')?.trim();
  if (actorRectName) {
    return actorRectName;
  }

  const nodeLabel = element.querySelector?.('.nodeLabel')?.textContent?.trim();
  if (nodeLabel) {
    return nodeLabel;
  }

  return null;
}

/**
 * Tìm node trong code_map khớp với khối flowchart hoặc actor của sequenceDiagram:
 * 1. Khớp chính xác theo `node.node_id === blockId`
 * 2. Hoặc khớp theo tên hàm/component `node.name === actorName` (hoặc `blockId`)
 */
export function findMatchedCodeNode(
  blockId: string | null,
  codeMapById: Map<string, CodeMapNode>,
  actorName?: string | null,
  codeMapByName?: Map<string, CodeMapNode>
): CodeMapNode | null {
  if (blockId) {
    const byId = codeMapById.get(blockId);
    if (byId) {
      return byId;
    }
  }

  if (actorName && codeMapByName) {
    const byName = codeMapByName.get(actorName);
    if (byName) {
      return byName;
    }
  }

  if (blockId && codeMapByName) {
    const byBlockAsName = codeMapByName.get(blockId);
    if (byBlockAsName) {
      return byBlockAsName;
    }
  }

  return null;
}

/**
 * Mermaid có thể để lại phần tử tạm (id bắt đầu bằng renderId hoặc "d" + renderId)
 * trực tiếp trong document.body khi render lỗi. Xóa chúng để không làm bẩn trang.
 */
function cleanupMermaidArtifacts(renderId: string) {
  document.body
    .querySelectorAll(`:scope > [id^="${renderId}"], :scope > [id^="d${renderId}"]`)
    .forEach((el) => el.remove());
}

/**
 * Component render sơ đồ kiến trúc/luồng xử lý bằng thư viện mermaid.
 *
 * Phân biệt hai loại khối trong sơ đồ:
 * - Khối có `id` TRÙNG `node_id` trong `codeMap` hoặc actor trùng `node.name`:
 *   gắn sự kiện click gọi `onOpenCode`, có viền tương tác xanh.
 * - Khối khái niệm không có trong `codeMap` (ví dụ `ReqReg`, `Client`, `DB`):
 *   giữ tĩnh, không gắn click và không báo lỗi.
 */
const MermaidView = memo(function MermaidView({
  diagram,
  codeMap = [],
  onOpenCode,
}: MermaidViewProps) {
  const svgHostRef = useRef<HTMLDivElement | null>(null);
  const onOpenCodeRef = useRef<OpenCodeFn | undefined>(onOpenCode);
  onOpenCodeRef.current = onOpenCode;
  const lastTriggerRef = useRef<{ key: string; at: number } | null>(null);

  const rawId = useId();
  const renderId = useMemo(
    () => `mermaid-${rawId.replace(/[^a-zA-Z0-9]/g, '')}`,
    [rawId]
  );

  const [svgVersion, setSvgVersion] = useState<number>(0);
  const [renderError, setRenderError] = useState<string | null>(null);
  const [showSource, setShowSource] = useState<boolean>(false);
  const [matchedNodes, setMatchedNodes] = useState<CodeMapNode[]>([]);
  const [isExpanded, setIsExpanded] = useState<boolean>(false);

  const { codeMapById, codeMapByName } = useMemo(() => {
    const byId = new Map<string, CodeMapNode>();
    const byName = new Map<string, CodeMapNode>();
    for (const node of codeMap) {
      byId.set(node.node_id, node);
      if (node.name && !byName.has(node.name)) {
        byName.set(node.name, node);
      }
    }
    return { codeMapById: byId, codeMapByName: byName };
  }, [codeMap]);

  // Effect 1: Chỉ parse & vẽ SVG 1 lần duy nhất khi `diagram` thay đổi, gán thẳng vào svgHostRef.
  useEffect(() => {
    const trimmed = diagram.trim();
    const host = svgHostRef.current;

    if (!trimmed) {
      if (host) {
        host.innerHTML = '';
      }
      setRenderError(null);
      setMatchedNodes([]);
      return;
    }

    let cancelled = false;
    ensureMermaidInitialized();
    const uniqueId = `${renderId}-${Date.now()}`;

    (async () => {
      try {
        await mermaid.parse(trimmed);
        const { svg } = await mermaid.render(uniqueId, trimmed);
        if (!cancelled && svgHostRef.current) {
          svgHostRef.current.innerHTML = svg;
          setRenderError(null);
          setSvgVersion((v) => v + 1);
        }
      } catch (error) {
        cleanupMermaidArtifacts(renderId);
        if (!cancelled) {
          if (svgHostRef.current) {
            svgHostRef.current.innerHTML = '';
          }
          setRenderError(
            error instanceof Error ? error.message : 'Không thể render sơ đồ Mermaid'
          );
          setShowSource(false);
          setMatchedNodes([]);
        }
      }
    })();

    return () => {
      cancelled = true;
      cleanupMermaidArtifacts(renderId);
    };
  }, [diagram, renderId]);

  // Effect 2: Gắn 1 listener duy nhất lên mỗi node/actor khớp codeMap; không gọi setState khi hover/click.
  useEffect(() => {
    const host = svgHostRef.current;
    if (!host || renderError) {
      return;
    }

    const svgElement = host.querySelector('svg');
    if (!svgElement) {
      setMatchedNodes([]);
      return;
    }

    const candidateGroups = new Set<Element>(
      Array.from(svgElement.querySelectorAll('g.node'))
    );
    svgElement.querySelectorAll('rect.actor, text.actor').forEach((actorEl) => {
      const actorGroup = actorEl.closest('g');
      if (actorGroup) {
        candidateGroups.add(actorGroup);
      }
    });

    const cleanups: Array<() => void> = [];
    const foundById = new Map<string, CodeMapNode>();

    let nodeIndex = 0;
    candidateGroups.forEach((group) => {
      if (group.classList.contains('node')) {
        group.classList.add(`mermaid-pastel-${nodeIndex % 4}`);
        nodeIndex += 1;
      }
      group.querySelectorAll('rect').forEach((rect) => {
        rect.setAttribute('rx', '8');
        rect.setAttribute('ry', '8');
      });

      const rawBlockId = extractMermaidBlockId(group);
      const actorName = extractMermaidActorName(group);
      const matched = findMatchedCodeNode(
        rawBlockId,
        codeMapById,
        actorName,
        codeMapByName
      );

      if (!matched) {
        // Khối/actor khái niệm (ví dụ ReqReg, User, API, Client, DB, B, C) không khớp codeMap nên giữ tĩnh.
        // TODO (Tuần 3): Gắn sự kiện click cho sơ đồ có id kiểu ReqReg
        return;
      }

      foundById.set(matched.node_id, matched);
      const label = `Mở mã nguồn: ${matched.file_path}:${matched.start_line}-${matched.end_line}`;
      group.classList.add('mermaid-node-clickable');
      group.setAttribute('role', 'button');
      group.setAttribute('tabindex', '0');
      group.setAttribute('aria-label', label);

      let titleEl = group.querySelector<SVGTitleElement>('title');
      if (!titleEl) {
        titleEl = document.createElementNS('http://www.w3.org/2000/svg', 'title');
        group.prepend(titleEl);
      }
      titleEl.textContent = label;

      const triggerOpenCode = () => {
        const key = `${matched.file_path}:${matched.start_line}-${matched.end_line}`;
        const now = Date.now();
        if (
          lastTriggerRef.current &&
          lastTriggerRef.current.key === key &&
          now - lastTriggerRef.current.at < 250
        ) {
          return;
        }
        lastTriggerRef.current = { key, at: now };
        onOpenCodeRef.current?.(matched.file_path, matched.start_line, matched.end_line);
      };

      const handleClick = (event: Event) => {
        event.stopPropagation();
        triggerOpenCode();
      };

      const handleKeyDown = (event: Event) => {
        const keyEvent = event as KeyboardEvent;
        if (keyEvent.key === 'Enter' || keyEvent.key === ' ') {
          keyEvent.preventDefault();
          keyEvent.stopPropagation();
          triggerOpenCode();
        }
      };

      group.addEventListener('click', handleClick);
      group.addEventListener('keydown', handleKeyDown);

      cleanups.push(() => {
        group.removeEventListener('click', handleClick);
        group.removeEventListener('keydown', handleKeyDown);
      });
    });

    setMatchedNodes(Array.from(foundById.values()));

    return () => {
      for (const cleanup of cleanups) {
        cleanup();
      }
    };
  }, [svgVersion, renderError, codeMapById, codeMapByName]);

  if (!diagram || !diagram.trim()) {
    return null;
  }

  if (renderError) {
    return (
      <div className="mermaid-card mermaid-card--error" role="alert">
        <div className="mermaid-error-body">
          <strong className="mermaid-error-title">
            Không thể vẽ sơ đồ do lỗi cú pháp Mermaid
          </strong>
          <p className="mermaid-error-text">
            Phần còn lại của tài liệu vẫn hiển thị bình thường. Kiểm tra lại mã sơ đồ gốc bên dưới.
          </p>
          <button
            type="button"
            className="mermaid-error-toggle"
            onClick={() => setShowSource((prev) => !prev)}
            aria-expanded={showSource}
          >
            {showSource ? 'Ẩn mã sơ đồ gốc' : 'Xem mã sơ đồ gốc'}
          </button>
        </div>
        {showSource && (
          <pre className="mermaid-error-detail">
            {diagram}
            {'\n\n'}
            {renderError}
          </pre>
        )}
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

      <div ref={svgHostRef} className="mermaid-svg-canvas mermaid-host" />

      {matchedNodes.length > 0 && (
        <p className="mermaid-note">
          Nhấn vào các khối có viền tương tác xanh để mở mã nguồn tương ứng
        </p>
      )}

      {matchedNodes.length > 0 && (
        <div className="mermaid-actions" aria-label="Các khối có thể xem code">
          {matchedNodes.map((node) => (
            <button
              key={node.node_id}
              type="button"
              className="mermaid-action-chip"
              onClick={() =>
                onOpenCodeRef.current?.(node.file_path, node.start_line, node.end_line)
              }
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
});

export default MermaidView;
