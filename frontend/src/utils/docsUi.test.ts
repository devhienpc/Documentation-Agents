import { describe, expect, it } from 'vitest';
import { buildDocTree } from '../components/DocTree';
import {
  extractMermaidActorName,
  extractMermaidBlockId,
  findMatchedCodeNode,
} from '../components/MermaidView';
import { normalizeSpecs, type CodeMapNode } from '../types/docs';

describe('buildDocTree', () => {
  it('dựng cây thư mục tự động từ path nhiều cấp', () => {
    const tree = buildDocTree([
      { docId: 'doc_overview', title: 'Overview', path: 'overview.md' },
      {
        docId: 'doc_auth',
        title: 'Auth',
        path: 'modules/server/routes/auth.md',
      },
      {
        docId: 'doc_tasks',
        title: 'Tasks',
        path: 'modules/server/routes/tasks.md',
      },
    ]);

    expect(tree).toHaveLength(2);
    expect(tree[0]).toMatchObject({ type: 'file', name: 'overview.md' });
    expect(tree[1]).toMatchObject({ type: 'folder', name: 'modules' });

    if (tree[1].type === 'folder') {
      const serverFolder = tree[1].children[0];
      expect(serverFolder).toMatchObject({ type: 'folder', name: 'server' });
      if (serverFolder.type === 'folder') {
        const routesFolder = serverFolder.children[0];
        expect(routesFolder).toMatchObject({ type: 'folder', name: 'routes' });
        if (routesFolder.type === 'folder') {
          expect(routesFolder.children.map((c) => c.name)).toEqual([
            'auth.md',
            'tasks.md',
          ]);
        }
      }
    }
  });
});

describe('normalizeSpecs', () => {
  it('giữ đúng thứ tự gốc của các key trong JSON (không sắp xếp bảng chữ cái)', () => {
    const objectSpecs = {
      'Z_Mục đích': 'Xác thực người dùng',
      'A_Inputs': 'gmail, password',
      'M_Kiểm tra lỗi': '400, 401, 503',
    };

    const normalizedFromObject = normalizeSpecs(objectSpecs);
    expect(normalizedFromObject.map((s) => s.key)).toEqual([
      'Z_Mục đích',
      'A_Inputs',
      'M_Kiểm tra lỗi',
    ]);

    const arraySpecs = [
      { key: 'Luồng gọi hàm', value: 'login -> signToken' },
      { key: 'Đặc tả hàm', value: 'signToken(userId)' },
      { key: 'Auth', value: 'JWT' },
    ];

    const normalizedFromArray = normalizeSpecs(arraySpecs);
    expect(normalizedFromArray.map((s) => s.key)).toEqual([
      'Luồng gọi hàm',
      'Đặc tả hàm',
      'Auth',
    ]);
  });
});

describe('Mermaid node_id mapping', () => {
  const sampleNodes: CodeMapNode[] = [
    {
      node_id: 'fn_server_routes_auth_post_login',
      name: 'POST /login',
      file_path: 'server/routes/auth.js',
      start_line: 55,
      end_line: 81,
      calls: [],
    },
    {
      node_id: 'fn_src_components_login_form',
      name: 'LoginForm',
      file_path: 'src/components/LoginForm.tsx',
      start_line: 10,
      end_line: 45,
      calls: [],
    },
  ];
  const codeMapById = new Map(sampleNodes.map((n) => [n.node_id, n]));
  const codeMapByName = new Map(sampleNodes.map((n) => [n.name, n]));

  it('khớp được id khối trùng với node_id và bỏ qua id kiểu ReqReg', () => {
    const fakeMatchedEl = {
      getAttribute: (attr: string) =>
        attr === 'id' ? 'flowchart-fn_server_routes_auth_post_login-0' : null,
    } as unknown as Element;

    const matchedId = extractMermaidBlockId(fakeMatchedEl);
    expect(matchedId).toBe('fn_server_routes_auth_post_login');
    expect(findMatchedCodeNode(matchedId, codeMapById)).toEqual(sampleNodes[0]);

    const fakeReqRegEl = {
      getAttribute: (attr: string) =>
        attr === 'id' ? 'flowchart-ReqReg-1' : null,
    } as unknown as Element;

    const reqRegId = extractMermaidBlockId(fakeReqRegEl);
    expect(reqRegId).toBe('ReqReg');
    expect(findMatchedCodeNode(reqRegId, codeMapById)).toBeNull();
  });

  it('khớp được actor trong sequenceDiagram theo tên hoặc node_id và bỏ qua actor khái niệm', () => {
    const fakeActorGroup = {
      getAttribute: () => null,
      querySelector: (selector: string) => {
        if (selector === 'text.actor') {
          return { textContent: 'LoginForm' };
        }
        if (selector === 'rect.actor') {
          return { getAttribute: (attr: string) => (attr === 'name' ? 'LoginForm' : null) };
        }
        return null;
      },
    } as unknown as Element;

    const actorBlockId = extractMermaidBlockId(fakeActorGroup);
    const actorName = extractMermaidActorName(fakeActorGroup);
    expect(actorName).toBe('LoginForm');
    expect(
      findMatchedCodeNode(actorBlockId, codeMapById, actorName, codeMapByName)
    ).toEqual(sampleNodes[1]);

    const fakeGenericActor = {
      getAttribute: () => null,
      querySelector: (selector: string) =>
        selector === 'text.actor' ? { textContent: 'Client' } : null,
    } as unknown as Element;

    expect(
      findMatchedCodeNode(
        extractMermaidBlockId(fakeGenericActor),
        codeMapById,
        extractMermaidActorName(fakeGenericActor),
        codeMapByName
      )
    ).toBeNull();
  });
});
