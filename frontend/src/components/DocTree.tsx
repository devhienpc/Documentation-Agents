import { useEffect, useMemo, useRef, useState } from 'react';
import type { DriftAlert } from '../types/docs';

/**
 * Một mục tài liệu trong cây thư mục tài liệu.
 */
export interface DocTreeItem {
  docId: string;
  title: string;
  path: string;
}

export interface DocTreeProps {
  /** Danh sách tài liệu cần hiển thị dạng cây */
  items: DocTreeItem[];
  /** ID tài liệu đang được chọn */
  selectedDocId?: string;
  /** Callback khi người dùng chọn một tài liệu */
  onSelect: (docId: string) => void;
  /** Mỗi lần giá trị này tăng lên, toàn bộ thư mục đang mở sẽ được thu gọn */
  collapseAllToken?: number;
  /** Danh sách cảnh báo Doc-Drift để đánh dấu huy hiệu đỏ cạnh các trang bị cũ */
  driftAlerts?: DriftAlert[];
  /** Khi bật bộ lọc chỉ hiện file cũ, tự động mở rộng toàn bộ thư mục chứa kết quả */
  forceExpandAll?: boolean;
}

export interface DocTreeFolderNode {
  type: 'folder';
  name: string;
  fullPath: string;
  children: DocTreeNode[];
}

export interface DocTreeFileNode {
  type: 'file';
  name: string;
  fullPath: string;
  item: DocTreeItem;
}

export type DocTreeNode = DocTreeFolderNode | DocTreeFileNode;

/**
 * Dựng cây thư mục tự động từ trường `path` của từng tài liệu
 * (ví dụ: `modules/server/routes/auth.md` -> modules -> server -> routes -> auth.md).
 */
export function buildDocTree(items: DocTreeItem[]): DocTreeNode[] {
  const root: DocTreeNode[] = [];

  for (const item of items) {
    const normalizedPath = item.path.replace(/\\/g, '/').replace(/^\/+|\/+$/g, '');
    const segments = normalizedPath ? normalizedPath.split('/').filter(Boolean) : [item.docId];

    let currentLevel = root;
    let accumulatedPath = '';

    for (let i = 0; i < segments.length; i += 1) {
      const segment = segments[i];
      accumulatedPath = accumulatedPath ? `${accumulatedPath}/${segment}` : segment;
      const isLast = i === segments.length - 1;

      if (isLast) {
        currentLevel.push({
          type: 'file',
          name: segment,
          fullPath: accumulatedPath,
          item,
        });
      } else {
        let folder = currentLevel.find(
          (node): node is DocTreeFolderNode =>
            node.type === 'folder' && node.name === segment
        );

        if (!folder) {
          folder = {
            type: 'folder',
            name: segment,
            fullPath: accumulatedPath,
            children: [],
          };
          currentLevel.push(folder);
        }

        currentLevel = folder.children;
      }
    }
  }

  return root;
}

/**
 * Gom đường dẫn của mọi thư mục trong cây để thu gọn hàng loạt.
 */
function collectFolderPaths(nodes: DocTreeNode[], acc: string[] = []): string[] {
  for (const node of nodes) {
    if (node.type === 'folder') {
      acc.push(node.fullPath);
      collectFolderPaths(node.children, acc);
    }
  }
  return acc;
}

function collectAncestorPathsForDoc(
  nodes: DocTreeNode[],
  targetDocId: string,
  ancestors: string[] = []
): string[] | null {
  for (const node of nodes) {
    if (node.type === 'file') {
      if (node.item.docId === targetDocId) {
        return ancestors;
      }
    } else {
      const found = collectAncestorPathsForDoc(node.children, targetDocId, [
        ...ancestors,
        node.fullPath,
      ]);
      if (found) {
        return found;
      }
    }
  }
  return null;
}

function folderContainsStale(
  folder: DocTreeFolderNode,
  staleByDocId: Map<string, DriftAlert>,
  staleByPath: Map<string, DriftAlert>
): boolean {
  for (const child of folder.children) {
    if (child.type === 'file') {
      if (staleByDocId.has(child.item.docId) || staleByPath.has(child.item.path)) {
        return true;
      }
    } else if (folderContainsStale(child, staleByDocId, staleByPath)) {
      return true;
    }
  }
  return false;
}

/**
 * Component hiển thị cây thư mục tài liệu bên thanh điều hướng trái.
 * Không sử dụng icon mặc định (emoji / icon thư viện / dấu đầu dòng mặc định).
 */
export default function DocTree({
  items,
  selectedDocId,
  onSelect,
  collapseAllToken = 0,
  driftAlerts = [],
  forceExpandAll = false,
}: DocTreeProps) {
  const [collapsedFolders, setCollapsedFolders] = useState<Record<string, boolean>>({});
  const itemButtonsRef = useRef<Map<string, HTMLButtonElement>>(new Map());
  const tree = useMemo(() => buildDocTree(items), [items]);

  const { staleByDocId, staleByPath } = useMemo(() => {
    const byId = new Map<string, DriftAlert>();
    const byPath = new Map<string, DriftAlert>();
    for (const alert of driftAlerts) {
      if (!alert.isStale) {
        continue;
      }
      if (alert.docId) {
        byId.set(alert.docId, alert);
      }
      if (alert.docPath) {
        byPath.set(alert.docPath, alert);
      }
    }
    return { staleByDocId: byId, staleByPath: byPath };
  }, [driftAlerts]);

  useEffect(() => {
    if (collapseAllToken === 0) {
      return;
    }
    const collapsed: Record<string, boolean> = {};
    for (const path of collectFolderPaths(tree)) {
      collapsed[path] = true;
    }
    setCollapsedFolders(collapsed);
    // Chỉ chạy khi người dùng bấm nút Thu gọn (token thay đổi)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [collapseAllToken]);

  // Mặc định mở thư mục chứa tài liệu đang xem & cuộn mượt tới mục đang chọn
  useEffect(() => {
    if (!selectedDocId) {
      return;
    }
    const ancestorPaths = collectAncestorPathsForDoc(tree, selectedDocId);
    if (ancestorPaths && ancestorPaths.length > 0) {
      setCollapsedFolders((prev) => {
        let changed = false;
        const next = { ...prev };
        for (const folderPath of ancestorPaths) {
          if (next[folderPath]) {
            next[folderPath] = false;
            changed = true;
          }
        }
        return changed ? next : prev;
      });
    }
    const rafId = window.requestAnimationFrame(() => {
      const btn = itemButtonsRef.current.get(selectedDocId);
      btn?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    });
    return () => window.cancelAnimationFrame(rafId);
  }, [selectedDocId, tree]);

  const toggleFolder = (folderPath: string) => {
    setCollapsedFolders((prev) => ({
      ...prev,
      [folderPath]: !prev[folderPath],
    }));
  };

  if (tree.length === 0) {
    return <p className="doc-tree-empty">Chưa có tài liệu nào.</p>;
  }

  const renderNodes = (nodes: DocTreeNode[], depth: number) => (
    <ul className={`doc-tree-list${depth > 0 ? ' doc-tree-list--nested' : ''}`} role={depth === 0 ? 'tree' : 'group'}>
      {nodes.map((node) => {
        if (node.type === 'folder') {
          const isCollapsed = forceExpandAll ? false : Boolean(collapsedFolders[node.fullPath]);
          const hasStaleDescendant =
            isCollapsed && folderContainsStale(node, staleByDocId, staleByPath);
          return (
            <li key={node.fullPath} className="doc-tree-item" role="treeitem" aria-expanded={!isCollapsed}>
              <button
                type="button"
                className={`doc-tree-folder${isCollapsed ? ' is-collapsed' : ''}`}
                onClick={() => toggleFolder(node.fullPath)}
                title={
                  hasStaleDescendant
                    ? `${node.name}/ — Có tài liệu cũ bên trong`
                    : `${node.name}/`
                }
              >
                <span className="doc-tree-caret" aria-hidden="true" />
                <span className="doc-tree-folder-name">{node.name}/</span>
                {hasStaleDescendant && (
                  <span
                    className="doc-tree-stale-dot"
                    title="Có tài liệu cũ bên trong"
                    aria-label="Có tài liệu cũ bên trong"
                  />
                )}
              </button>
              {!isCollapsed && renderNodes(node.children, depth + 1)}
            </li>
          );
        }

        const isSelected = node.item.docId === selectedDocId;
        const staleAlert =
          staleByDocId.get(node.item.docId) ?? staleByPath.get(node.item.path);
        return (
          <li key={node.item.docId} className="doc-tree-item" role="treeitem" aria-selected={isSelected}>
            <button
              ref={(el) => {
                if (el) {
                  itemButtonsRef.current.set(node.item.docId, el);
                } else {
                  itemButtonsRef.current.delete(node.item.docId);
                }
              }}
              type="button"
              className={`doc-tree-file${isSelected ? ' is-active' : ''}`}
              onClick={() => onSelect(node.item.docId)}
              title={
                staleAlert
                  ? `${node.item.title} (${node.item.path}) — Tài liệu có thể đã cũ: ${staleAlert.reason}`
                  : `${node.item.title} (${node.item.path})`
              }
              aria-current={isSelected ? 'page' : undefined}
            >
              <span className="doc-tree-file-name">{node.name}</span>
              {staleAlert && (
                <span
                  className="doc-tree-stale-dot"
                  title={`Tài liệu có thể đã cũ: ${staleAlert.reason}`}
                  aria-label="Tài liệu có thể đã cũ"
                />
              )}
            </button>
          </li>
        );
      })}
    </ul>
  );

  return (
    <nav className="doc-tree" aria-label="Cây tài liệu">
      {renderNodes(tree, 0)}
    </nav>
  );
}
