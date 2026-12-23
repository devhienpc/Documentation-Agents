import { describe, expect, it } from 'vitest';
import {
  buildCitationHref,
  enrichMarkdownWithSourceNodes,
  extractCitations,
  linkifyCitationsForMarkdown,
  normalizeCitation,
  parseCitation,
  parseCitationHref,
  splitTextWithCitations,
  type SourceCodeNode,
} from './parseCitation';

describe('parseCitation', () => {
  it('parses standard bracketed citation [server/routes/auth.js:9-11]', () => {
    expect(parseCitation('[server/routes/auth.js:9-11]')).toEqual({
      filePath: 'server/routes/auth.js',
      startLine: 9,
      endLine: 11,
    });
  });

  it('parses citation without brackets and trims whitespace', () => {
    expect(parseCitation('  src/main/App.java:10-42  ')).toEqual({
      filePath: 'src/main/App.java',
      startLine: 10,
      endLine: 42,
    });
  });

  it('parses single-line citation [server/routes/auth.js:9]', () => {
    expect(parseCitation('[server/routes/auth.js:9]')).toEqual({
      filePath: 'server/routes/auth.js',
      startLine: 9,
      endLine: 9,
    });
  });

  it('returns null for invalid citation format, missing lines, reversed ranges, or URL', () => {
    expect(parseCitation('invalid-citation')).toBeNull();
    expect(parseCitation('[https://localhost:8080-9000]')).toBeNull();
    expect(parseCitation('[server/routes/auth.js]')).toBeNull();
    expect(parseCitation('[server/routes/auth.js:]')).toBeNull();
    expect(parseCitation('[server/routes/auth.js:abc-def]')).toBeNull();
    expect(parseCitation('[server/routes/auth.js:10-abc]')).toBeNull();
    expect(parseCitation('[server/routes/auth.js:0-10]')).toBeNull();
    expect(parseCitation('[server/routes/auth.js:25-10]')).toBeNull();
    expect(parseCitation('[server/routes/auth.js:10-20')).toBeNull();
    expect(parseCitation('server/routes/auth.js:10-20]')).toBeNull();
    expect(parseCitation('[xem file/auth.js:10-20]')).toBeNull();
    expect(parseCitation('[../secret.js:1-5]')).toBeNull();
  });

  it('normalizes valid citation objects and rejects malformed objects', () => {
    expect(
      normalizeCitation({ file_path: 'server/routes/auth.js', start_line: 9, end_line: 28 })
    ).toEqual({
      filePath: 'server/routes/auth.js',
      startLine: 9,
      endLine: 28,
    });
    expect(normalizeCitation({ file_path: '', start_line: 1, end_line: 2 })).toBeNull();
    expect(normalizeCitation({ file_path: 'a.js', start_line: 0, end_line: 0 })).toBeNull();
    expect(normalizeCitation({ file_path: 'a.js', start_line: 20, end_line: 10 })).toBeNull();
  });
});

describe('splitTextWithCitations & extractCitations', () => {
  it('keeps malformed citations as plain text safely alongside valid citations', () => {
    const text =
      'Lỗi [server/auth.js] hoặc [server/auth.js:0-5] hoặc [server/auth.js:20-10] và [server/auth.js:10-abc] vẫn là text, còn [server/routes/auth.js:9-28] là link.';
    const segments = splitTextWithCitations(text);

    expect(segments).toEqual([
      {
        type: 'text',
        text: 'Lỗi [server/auth.js] hoặc [server/auth.js:0-5] hoặc [server/auth.js:20-10] và [server/auth.js:10-abc] vẫn là text, còn ',
      },
      {
        type: 'citation',
        raw: '[server/routes/auth.js:9-28]',
        citation: { filePath: 'server/routes/auth.js', startLine: 9, endLine: 28 },
      },
      { type: 'text', text: ' là link.' },
    ]);
    expect(extractCitations(text)).toEqual([
      { filePath: 'server/routes/auth.js', startLine: 9, endLine: 28 },
    ]);
  });

  it('splits mixed prose and multiple citations while ignoring markdown links', () => {
    const text =
      'Xem `loginHandler` [server/routes/auth.js:9-28] và [tài liệu](https://example.com) tại [server/services/authService.js:15-32].';
    const segments = splitTextWithCitations(text);

    expect(segments).toEqual([
      { type: 'text', text: 'Xem `loginHandler` ' },
      {
        type: 'citation',
        raw: '[server/routes/auth.js:9-28]',
        citation: { filePath: 'server/routes/auth.js', startLine: 9, endLine: 28 },
      },
      { type: 'text', text: ' và [tài liệu](https://example.com) tại ' },
      {
        type: 'citation',
        raw: '[server/services/authService.js:15-32]',
        citation: { filePath: 'server/services/authService.js', startLine: 15, endLine: 32 },
      },
      { type: 'text', text: '.' },
    ]);
  });

  it('extracts unique citations in appearance order', () => {
    const text =
      'Một [server/routes/auth.js:9-28], hai [server/routes/auth.js:9-28], ba [server/utils/jwt.js:5-18].';
    expect(extractCitations(text)).toEqual([
      { filePath: 'server/routes/auth.js', startLine: 9, endLine: 28 },
      { filePath: 'server/utils/jwt.js', startLine: 5, endLine: 18 },
    ]);
  });
});

describe('enrichMarkdownWithSourceNodes', () => {
  const codeMap: SourceCodeNode[] = [
    {
      node_id: 'node-auth-login',
      name: 'loginHandler',
      file_path: 'server/routes/auth.js',
      start_line: 9,
      end_line: 28,
    },
    {
      node_id: 'node-auth-verify',
      name: 'verifyPassword',
      file_path: 'server/services/authService.js',
      start_line: 15,
      end_line: 32,
    },
    {
      node_id: 'node-jwt-sign',
      name: 'signAccessToken',
      file_path: 'server/utils/jwt.js',
      start_line: 5,
      end_line: 18,
    },
  ];

  it('appends citations for matched function names from source_node_ids without duplicating existing citations', () => {
    const markdown =
      'Luồng đăng nhập xử lý tại `loginHandler` [server/routes/auth.js:9-28], kiểm tra mật khẩu qua `verifyPassword` và cấp JWT.';

    const enriched = enrichMarkdownWithSourceNodes(markdown, codeMap, [
      'node-auth-login',
      'node-auth-verify',
      'node-jwt-sign',
    ]);

    expect(enriched).toBe(
      'Luồng đăng nhập xử lý tại `loginHandler` [server/routes/auth.js:9-28], kiểm tra mật khẩu qua `verifyPassword` [server/services/authService.js:15-32] và cấp JWT.'
    );
  });

  it('does not touch fenced code blocks when enriching function names', () => {
    const markdown = '```js\nverifyPassword(input);\n```\nXem hàm verifyPassword.';
    const enriched = enrichMarkdownWithSourceNodes(markdown, codeMap, ['node-auth-verify']);

    expect(enriched).toBe(
      '```js\nverifyPassword(input);\n```\nXem hàm verifyPassword [server/services/authService.js:15-32].'
    );
  });
});

describe('linkifyCitationsForMarkdown & parseCitationHref', () => {
  it('converts citations to #cite anchors outside code blocks and round-trips href', () => {
    const markdown = 'Xem [server/routes/auth.js:9-28] và `[ignore:1-2]`';
    const linked = linkifyCitationsForMarkdown(markdown);
    const expectedHref = buildCitationHref({
      filePath: 'server/routes/auth.js',
      startLine: 9,
      endLine: 28,
    });

    expect(linked).toBe(`Xem [[server/routes/auth.js:9-28]](${expectedHref}) và \`[ignore:1-2]\``);
    expect(parseCitationHref(expectedHref)).toEqual({
      filePath: 'server/routes/auth.js',
      startLine: 9,
      endLine: 28,
    });
  });

  it('leaves malformed citations as plain text without converting to #cite links', () => {
    const markdown = 'Lỗi [broken.js:0-0] và [reversed.js:30-10] hoặc [../secret.js:1-5] và [onlyfile.js].';
    expect(linkifyCitationsForMarkdown(markdown)).toBe(markdown);
    expect(splitTextWithCitations(markdown)).toEqual([{ type: 'text', text: markdown }]);
  });
});
