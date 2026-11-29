export interface CodeViewerProps {
  /** Đường dẫn file mã nguồn tương đối trong repository */
  filePath: string;
  /** Nội dung mã nguồn cần hiển thị */
  code: string;
  /** Dòng bắt đầu highlight (1-based) */
  startLine?: number;
  /** Dòng kết thúc highlight (1-based) */
  endLine?: number;
}

/**
 * Component hiển thị mã nguồn kèm số dòng và tô sáng đoạn được trích dẫn.
 * TODO: Hiển thị số dòng và cuộn/highlight từ startLine đến endLine.
 */
export default function CodeViewer(_props: CodeViewerProps) {
  return (
    <div>
      {/* TODO: Render mã nguồn với line numbers và highlight */}
      <p>CodeViewer (TODO)</p>
    </div>
  );
}
