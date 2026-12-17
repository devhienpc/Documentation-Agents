export interface ParsedCitation {
  filePath: string;
  startLine: number;
  endLine: number;
  verified?: boolean;
  verificationReason?: string;
}

export interface SourceCodeNode {
  node_id: string;
  name: string;
  file_path: string;
  start_line: number;
  end_line: number;
}

export type TextSegment =
  | { type: 'text'; text: string }
  | { type: 'citation'; raw: string; citation: ParsedCitation };

const CITE_HREF_PREFIX = '#cite:';
const INLINE_CITATION_REGEX = /\[([^\[\]\r\n:\s][^\[\]\r\n\s]*?):(\d+)(?:-(\d+))?\](?!\()/g;
const FENCED_CODE_BLOCK_REGEX = /(```[\s\S]*?```)/g;
const INLINE_CODE_OR_LINK_REGEX = /(`[^`\r\n]+`|\[[^\]\r\n]+?\]\([^)\r\n]*?\)|\[[^\[\]\r\n\s]+?:\d+(?:-\d+)?\])/g;

function isValidFilePath(filePath: string): boolean {
  if (!filePath || /\s/.test(filePath)) {
    return false;
  }
  if (/^[a-z][a-z0-9+.-]*:\/\//i.test(filePath)) {
    return false;
  }
  if (filePath.includes('[') || filePath.includes(']') || filePath.includes('..')) {
    return false;
  }
  return true;
}

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/**
 * Format đối tượng citation thành chuỗi `[file_path:start-end]`.
 */
export function formatCitation(filePath: string, startLine: number, endLine: number): string {
  return `[${filePath}:${startLine}-${endLine}]`;
}

/**
 * Tạo anchor href nội bộ cho react-markdown từ thông tin citation.
 */
export function buildCitationHref(citation: ParsedCitation): string {
  return `${CITE_HREF_PREFIX}${encodeURIComponent(citation.filePath)}:${citation.startLine}-${citation.endLine}`;
}

/**
 * Giải mã anchor `#cite:<encodedFilePath>:<start>-<end>` từ MarkdownView.
 */
export function parseCitationHref(href?: string): ParsedCitation | null {
  if (!href || !href.startsWith(CITE_HREF_PREFIX)) {
    return null;
  }

  const payload = href.slice(CITE_HREF_PREFIX.length);
  const match = /^(.+):(\d+)-(\d+)$/.exec(payload);
  if (!match) {
    return null;
  }

  try {
    const filePath = decodeURIComponent(match[1]);
    const startLine = Number.parseInt(match[2], 10);
    const endLine = Number.parseInt(match[3], 10);
    if (
      !isValidFilePath(filePath) ||
      !Number.isSafeInteger(startLine) ||
      !Number.isSafeInteger(endLine) ||
      startLine < 1 ||
      endLine < startLine
    ) {
      return null;
    }
    return { filePath, startLine, endLine };
  } catch {
    return null;
  }
}

/**
 * Parse chuỗi trích dẫn dạng `[server/routes/auth.js:9-11]` thành `{ filePath, startLine, endLine }`.
 * Hỗ trợ có hoặc không có ngoặc vuông đối xứng bao quanh, hoặc 1 dòng `[file:10]`.
 * Chuỗi thiếu số dòng, số dòng < 1, endLine < startLine hoặc sai cú pháp đều trả về `null`.
 */
export function parseCitation(raw: string): ParsedCitation | null {
  if (typeof raw !== 'string') {
    return null;
  }

  const trimmed = raw.trim();
  const hasOpen = trimmed.startsWith('[');
  const hasClose = trimmed.endsWith(']');
  if (hasOpen !== hasClose) {
    return null;
  }

  const match = /^\[?([^\[\]:\s]+):(\d+)(?:-(\d+))?\]?$/.exec(trimmed);
  if (!match) {
    return null;
  }

  const filePath = match[1].trim();
  const startLine = Number.parseInt(match[2], 10);
  const endLine = match[3] ? Number.parseInt(match[3], 10) : startLine;

  if (
    !isValidFilePath(filePath) ||
    !Number.isSafeInteger(startLine) ||
    !Number.isSafeInteger(endLine) ||
    startLine < 1 ||
    endLine < startLine
  ) {
    return null;
  }

  return { filePath, startLine, endLine };
}

/**
 * Chuẩn hóa và kiểm tra đối tượng citation bất kỳ (ví dụ từ mảng `citations` của Backend API).
 * Trả về `null` nếu thiếu filePath hoặc số dòng không hợp lệ.
 */
export function normalizeCitation(input: unknown): ParsedCitation | null {
  if (typeof input === 'string') {
    return parseCitation(input);
  }
  if (!input || typeof input !== 'object') {
    return null;
  }

  const record = input as Record<string, unknown>;
  const rawPath = record.filePath ?? record.file_path;
  const rawStart = record.startLine ?? record.start_line;
  const rawEnd = record.endLine ?? record.end_line;

  if (typeof rawPath !== 'string') {
    return null;
  }
  const filePath = rawPath.trim();
  const startLine = typeof rawStart === 'number' ? rawStart : Number(rawStart);
  const endLine =
    rawEnd === undefined || rawEnd === null
      ? startLine
      : typeof rawEnd === 'number'
        ? rawEnd
        : Number(rawEnd);

  if (
    !isValidFilePath(filePath) ||
    !Number.isSafeInteger(startLine) ||
    !Number.isSafeInteger(endLine) ||
    startLine < 1 ||
    endLine < startLine
  ) {
    return null;
  }

  const explicitUnverified =
    record.verified === false ||
    record.is_verified === false ||
    record.unverified === true ||
    (typeof record.status === 'string' && record.status.toUpperCase() === 'UNVERIFIED');

  const reason =
    typeof record.reason === 'string' && record.reason.trim()
      ? record.reason.trim()
      : typeof record.warning === 'string' && record.warning.trim()
        ? record.warning.trim()
        : undefined;

  const result: ParsedCitation = { filePath, startLine, endLine };
  if (explicitUnverified) {
    result.verified = false;
    if (reason) {
      result.verificationReason = reason;
    }
  }
  return result;
}

/**
 * Tách một đoạn văn bản bất kỳ thành các phần text thường và citation `[file_path:start-end]`.
 * Dùng chung cho cả Markdown và Chat.
 */
export function splitTextWithCitations(text: string): TextSegment[] {
  if (!text) {
    return [];
  }

  const segments: TextSegment[] = [];
  const regex = new RegExp(INLINE_CITATION_REGEX.source, 'g');
  let lastIndex = 0;

  for (const match of text.matchAll(regex)) {
    const index = match.index ?? 0;
    const raw = match[0];
    const parsed = parseCitation(raw);

    if (!parsed) {
      continue;
    }

    if (index > lastIndex) {
      segments.push({ type: 'text', text: text.slice(lastIndex, index) });
    }

    segments.push({ type: 'citation', raw, citation: parsed });
    lastIndex = index + raw.length;
  }

  if (lastIndex < text.length) {
    segments.push({ type: 'text', text: text.slice(lastIndex) });
  }

  return segments;
}

/**
 * Trích xuất danh sách citation duy nhất có trong văn bản.
 */
export function extractCitations(text: string): ParsedCitation[] {
  const seen = new Set<string>();
  const citations: ParsedCitation[] = [];

  for (const segment of splitTextWithCitations(text)) {
    if (segment.type !== 'citation') {
      continue;
    }
    const key = formatCitation(
      segment.citation.filePath,
      segment.citation.startLine,
      segment.citation.endLine
    );
    if (!seen.has(key)) {
      seen.add(key);
      citations.push(segment.citation);
    }
  }

  return citations;
}

/**
 * Nếu markdown từ Nhóm 2.1 chưa chèn sẵn `[file_path:start-end]` cho các hàm được nhắc tới,
 * tạm nối trích dẫn bằng cách khớp tên hàm trong `source_node_ids` với `code_map`.
 */
export function enrichMarkdownWithSourceNodes(
  markdown: string,
  codeMap: SourceCodeNode[] = [],
  sourceNodeIds?: string[]
): string {
  if (!markdown || !sourceNodeIds || sourceNodeIds.length === 0 || codeMap.length === 0) {
    return markdown;
  }

  const allowedIds = new Set(sourceNodeIds);
  const candidateNodes = codeMap
    .filter((node) => allowedIds.has(node.node_id) && node.name.trim().length > 0)
    .sort((a, b) => b.name.length - a.name.length);

  if (candidateNodes.length === 0) {
    return markdown;
  }

  const injectIntoPlainSegment = (segment: string, fullContextAfter: string): string => {
    let updated = segment;
    for (const node of candidateNodes) {
      const citationText = formatCitation(node.file_path, node.start_line, node.end_line);
      const escapedName = escapeRegExp(node.name);
      // Khớp dạng `fnName` hoặc tên hàm đứng độc lập, không ghi đè nếu ngay sau đã có [file:start-end]
      const pattern = new RegExp(`(\`${escapedName}\`|(?<![\\w$])${escapedName}(?![\\w$]))`, 'g');

      updated = updated.replace(pattern, (matched, _g1, offset: number, whole: string) => {
        const afterInSegment = whole.slice(offset + matched.length);
        const trailing = afterInSegment.length > 0 ? afterInSegment : fullContextAfter;
        if (/^\s*\[[^\]\r\n]+?:\d+(?:-\d+)?\]/.test(trailing)) {
          return matched;
        }
        return `${matched} ${citationText}`;
      });
    }
    return updated;
  };

  return markdown
    .split(FENCED_CODE_BLOCK_REGEX)
    .map((block, blockIdx) => {
      if (blockIdx % 2 === 1) {
        return block;
      }

      const tokens = block.split(INLINE_CODE_OR_LINK_REGEX);
      return tokens
        .map((token, idx) => {
          if (!token) {
            return token;
          }
          const remainingAfter = tokens.slice(idx + 1).join('');

          // Nếu là inline code dạng `fnName` (không phải link hay citation), vẫn kiểm tra khớp tên hàm
          if (token.startsWith('`') && token.endsWith('`')) {
            const inner = token.slice(1, -1);
            const matchedNode = candidateNodes.find((node) => node.name === inner);
            if (!matchedNode) {
              return token;
            }
            if (/^\s*\[[^\]\r\n]+?:\d+(?:-\d+)?\]/.test(remainingAfter)) {
              return token;
            }
            return `${token} ${formatCitation(
              matchedNode.file_path,
              matchedNode.start_line,
              matchedNode.end_line
            )}`;
          }

          // Giữ nguyên markdown link [label](url) hoặc citation [file:start-end]
          if (token.startsWith('[')) {
            return token;
          }

          return injectIntoPlainSegment(token, remainingAfter);
        })
        .join('');
    })
    .join('');
}

/**
 * Chuyển các chuỗi `[file_path:start-end]` trong Markdown thành link anchor `#cite:...`
 * để react-markdown render thành link bấm được.
 */
export function linkifyCitationsForMarkdown(markdown: string): string {
  if (!markdown) {
    return markdown;
  }

  return markdown
    .split(FENCED_CODE_BLOCK_REGEX)
    .map((block, blockIdx) => {
      if (blockIdx % 2 === 1) {
        return block;
      }

      return block
        .split(/(`[^`\r\n]+`)/g)
        .map((part, partIdx) => {
          if (partIdx % 2 === 1) {
            return part;
          }

          return part.replace(new RegExp(INLINE_CITATION_REGEX.source, 'g'), (raw) => {
            const parsed = parseCitation(raw);
            if (!parsed) {
              return raw;
            }
            return `[${raw}](${buildCitationHref(parsed)})`;
          });
        })
        .join('');
    })
    .join('');
}
