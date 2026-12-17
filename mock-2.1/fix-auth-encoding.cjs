
const fs = require('fs');
const path = require('path');
const iconv = require('iconv-lite');
const assert = require('assert');

const filePath = path.join(
  __dirname,
  'fixtures',
  'auth_base.json'
);

const original = fs.readFileSync(filePath, 'utf8');

const document = JSON.parse(
  original.replace(/^\uFEFF/, '')
);

function fixText(value) {
  if (typeof value !== 'string') {
    return value;
  }

  if (!/[├┤╗║ß─╞]/.test(value)) {
    return value;
  }

  const bytes = iconv.encode(value, 'cp437');

  // Khong chuyen doi neu khong the khoi phuc an toan.
  if (iconv.decode(bytes, 'cp437') !== value) {
    throw new Error('CP437 round-trip failed');
  }

  const decoded = bytes.toString('utf8');

  if (decoded.includes('\uFFFD')) {
    throw new Error('Invalid UTF-8 after conversion');
  }

  return decoded;
}

const fixed = {
  ...document,
  title: fixText(document.title),
  markdown: fixText(document.markdown),
  mermaid_diagram: fixText(document.mermaid_diagram),
  specs: document.specs.map(spec => ({
    ...spec,
    key: fixText(spec.key),
    value: fixText(spec.value)
  }))
};

assert.strictEqual(
  fixed.doc_id,
  'doc_module_feature_auth'
);

assert.strictEqual(
  fixed.title,
  'Tài liệu Kỹ thuật Module Xác thực (Feature: Auth)'
);

assert.deepStrictEqual(
  fixed.source_node_ids,
  document.source_node_ids
);

const backupPath = filePath + '.bak';

if (!fs.existsSync(backupPath)) {
  fs.copyFileSync(filePath, backupPath);
}

fs.writeFileSync(
  filePath,
  JSON.stringify(fixed, null, 2),
  'utf8'
);

console.log('Encoding fixed successfully');
console.log('Document ID:', fixed.doc_id);
console.log('Title:', fixed.title);
console.log('Specs:', fixed.specs.length);
console.log('Title HEX:',
  Buffer.from(fixed.title, 'utf8').toString('hex')
);
console.log('Backup:', backupPath);
