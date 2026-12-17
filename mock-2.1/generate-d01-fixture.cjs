const fs = require('fs');
const path = require('path');
const assert = require('assert');

const BASE_SHA =
  '58629bb3d8713716511c1c59263c3f8c86816474';

const CASE_SHA =
  'c37b80797cee775d7b9e490816d10a6cc34663b2';

const DOC_ID = 'doc_module_feature_auth';
const AUTH_FILE = 'server/routes/auth.js';

const fixturesDir = path.join(__dirname, 'fixtures');

function readJson(file) {
  return JSON.parse(
    fs.readFileSync(file, 'utf8').replace(/^\uFEFF/, '')
  );
}

const base = readJson(
  path.join(__dirname, 'result_1.json')
);

const document = readJson(
  path.join(fixturesDir, 'auth_base.json')
);

assert.strictEqual(base.commit_sha, BASE_SHA);
assert.strictEqual(document.doc_id, DOC_ID);
assert(Array.isArray(document.specs));
assert(Array.isArray(document.source_node_ids));

let replacementCount = 0;

function updateTokenExpiry(value) {
  if (typeof value !== 'string') {
    return value;
  }

  const replacements = [
    [/\b7d\b/g, '1d'],
    [/\b7\s+ngày\b/gu, '1 ngày'],
    [/\b7\s+days?\b/gi, '1 day']
  ];

  let result = value;

  for (const [pattern, replacement] of replacements) {
    result = result.replace(pattern, () => {
      replacementCount++;
      return replacement;
    });
  }

  return result;
}

document.markdown =
  updateTokenExpiry(document.markdown);

document.mermaid_diagram =
  updateTokenExpiry(document.mermaid_diagram);

document.specs = document.specs.map(spec => ({
  ...spec,
  value: updateTokenExpiry(spec.value)
}));

assert(
  replacementCount > 0,
  'No token expiry references were updated'
);

const authNodes = base.code_map.filter(
  node => node.file_path === AUTH_FILE
);

assert(authNodes.length > 0, 'No auth nodes found');

const fixture = {
  status: 'done',
  commit_sha: CASE_SHA,
  changed_files: [AUTH_FILE],
  code_map: authNodes,
  documents: [document]
};

const outputPath = path.join(
  fixturesDir,
  `${CASE_SHA}.json`
);

fs.writeFileSync(
  outputPath,
  JSON.stringify(fixture, null, 2),
  'utf8'
);

console.log('Fixture generated successfully');
console.log('Commit SHA:', CASE_SHA);
console.log('Document ID:', DOC_ID);
console.log('Code map nodes:', authNodes.length);
console.log('Documents:', fixture.documents.length);
console.log('Replacements:', replacementCount);
console.log('Output:', outputPath);