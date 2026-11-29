export interface MermaidViewProps {
  /** Chuỗi định nghĩa sơ đồ Mermaid (flowchart, sequenceDiagram, ...) */
  diagram: string;
}

/**
 * Component render sơ đồ kiến trúc/luồng xử lý bằng thư viện mermaid.
 * TODO: Khởi tạo mermaid và render SVG từ props.diagram.
 */
export default function MermaidView(_props: MermaidViewProps) {
  return (
    <div>
      {/* TODO: Render sơ đồ Mermaid */}
      <p>MermaidView (TODO)</p>
    </div>
  );
}
