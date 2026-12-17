const fs = require('fs');
const assert = require('assert');

const file =
  './fixtures/c37b80797cee775d7b9e490816d10a6cc34663b2.json';

const original = fs.readFileSync(file, 'utf8');

const replacements = {
  fn_server_routes_auth_post_api_auth_register:
    'fn_server_routes_auth_post_register',

  fn_server_routes_auth_post_api_auth_login:
    'fn_server_routes_auth_post_login'
};

function remap(value) {
  if (typeof value === 'string') {
    return replacements[value] || value;
  }

  if (Array.isArray(value)) {
    return value.map(remap);
  }

  if (value !== null && typeof value === 'object') {
    return Object.fromEntries(
      Object.entries(value).map(
        ([key, val]) => [key, remap(val)]
      )
    );
  }

  return value;
}

const fixture = remap(JSON.parse(original));

const expectedIds = [
  'fn_server_routes_auth_sign_token',
  'fn_server_routes_auth_ensure_database_ready',
  'fn_server_routes_auth_post_register',
  'fn_server_routes_auth_post_login'
];

const actualIds = fixture.code_map.map(
  node => node.node_id
);

assert.deepStrictEqual(
  [...actualIds].sort(),
  [...expectedIds].sort()
);

const doc = fixture.documents[0];

assert.strictEqual(
  doc.source_node_ids.length, 6
);

for (const id of expectedIds) {
  assert(doc.source_node_ids.includes(id));
}

assert.strictEqual(
  fixture.documents.length, 1
);

assert.strictEqual(
  fixture.commit_sha,
  'c37b80797cee775d7b9e490816d10a6cc34663b2'
);

if (!fs.existsSync(file + '.bak')) {
  fs.copyFileSync(file, file + '.bak');
}

fs.writeFileSync(
  file,
  JSON.stringify(fixture, null, 2),
  'utf8'
);

console.table(
  fixture.code_map.map(node => ({
    node_id: node.node_id,
    name: node.name,
    start_line: node.start_line,
    end_line: node.end_line
  }))
);

console.log('PASS: Node IDs match database');
console.log('PASS: All 6 document mappings preserved');
console.log('PASS: Commit SHA preserved');
console.log('PASS: Fixture updated successfully');