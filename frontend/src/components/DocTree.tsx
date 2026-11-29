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
}

/**
 * Component hiển thị cây thư mục tài liệu bên thanh điều hướng trái.
 * TODO: Dựng cấu trúc cây theo path và highlight mục đang chọn.
 */
export default function DocTree(_props: DocTreeProps) {
  return (
    <div>
      {/* TODO: Render cây tài liệu từ props.items */}
      <p>DocTree (TODO)</p>
    </div>
  );
}
