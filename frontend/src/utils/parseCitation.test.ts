import { describe, expect, it } from 'vitest';
import { parseCitation } from './parseCitation';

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

  it('returns null for invalid citation format', () => {
    expect(parseCitation('invalid-citation')).toBeNull();
  });
});
