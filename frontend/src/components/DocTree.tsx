import { useEffect, useMemo, useState } from 'react';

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

/**
 * Component hiển thị cây thư mục tài liệu bên thanh điều hướng trái.
 * Không sử dụng icon mặc định (emoji / icon thư viện / dấu đầu dòng mặc định).
 */
export default function DocTree({
  items,
  selectedDocId,
  onSelect,
  collapseAllToken = 0,
}: DocTreeProps) {
  const [collapsedFolders, setCollapsedFolders] = useState<Record<string, boolean>>({});
  const tree = useMemo(() => buildDocTree(items), [items]);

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
          const isCollapsed = Boolean(collapsedFolders[node.fullPath]);
          return (
            <li key={node.fullPath} className="doc-tree-item" role="treeitem" aria-expanded={!isCollapsed}>
              <button
                type="button"
                className={`doc-tree-folder${isCollapsed ? ' is-collapsed' : ''}`}
                onClick={() => toggleFolder(node.fullPath)}
              >
                <span className="doc-tree-caret" aria-hidden="true" />
                <span className="doc-tree-folder-name">{node.name}/</span>
              </button>
              {!isCollapsed && renderNodes(node.children, depth + 1)}
            </li>
          );
        }

        const isSelected = node.item.docId === selectedDocId;
        return (
          <li key={node.item.docId} className="doc-tree-item" role="treeitem" aria-selected={isSelected}>
            <button
              type="button"
              className={`doc-tree-file${isSelected ? ' is-active' : ''}`}
              onClick={() => onSelect(node.item.docId)}
              title={`${node.item.title} (${node.item.path})`}
              aria-current={isSelected ? 'page' : undefined}
            >
              <span className="doc-tree-file-name">{node.name}</span>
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
