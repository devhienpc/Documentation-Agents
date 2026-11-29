export interface MarkdownViewProps {
  /** Nội dung Markdown của tài liệu */
  content: string;
  /** Callback tùy chọn khi người dùng bấm vào một trích dẫn [file:start-end] */
  onCitationClick?: (citation: string) => void;
}

/**
 * Component hiển thị nội dung tài liệu dạng Markdown (sử dụng react-markdown).
 * TODO: Tích hợp react-markdown và xử lý click vào trích dẫn mã nguồn.
 */
export default function MarkdownView(_props: MarkdownViewProps) {
  return (
    <div>
      {/* TODO: Render Markdown bằng react-markdown */}
      <p>MarkdownView (TODO)</p>
    </div>
  );
}
