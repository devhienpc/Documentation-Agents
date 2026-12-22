const fs = require("fs");
const path = require("path");

const baseSha = "58629bb3d8713716511c1c59263c3f8c86816474";
const headSha = "c37b80797cee775d7b9e490816d10a6cc34663b2";
const authFile = "server/routes/auth.js";

const base = JSON.parse(
    fs.readFileSync(
        path.join(__dirname, "result_1.json"),
        "utf8"
    ).replace(/^\uFEFF/, "")
);

if (base.commit_sha !== baseSha) {
    throw new Error("Wrong base commit");
}

const nodes = base.code_map.filter(
    node => node.file_path === authFile
);

const nodeIds = new Set(
    nodes.map(node => node.node_id)
);

const documents = base.documents.filter(doc =>
    doc.doc_id === "doc_overview" ||
    (doc.source_node_ids || []).some(
        id => nodeIds.has(id)
    )
);

if (nodes.length !== 4 || documents.length !== 5) {
    throw new Error("Unexpected node or document count");
}

const tokenDoc = documents.find(
    doc => doc.doc_id ===
        "doc_fn_server_routes_auth_sign_token"
);

if (!tokenDoc || !tokenDoc.markdown.includes("7d")) {
    throw new Error("Original token expiry not found");
}

tokenDoc.markdown =
    tokenDoc.markdown.replace(/\b7d\b/g, "1d");

const overview = documents.find(
    doc => doc.doc_id === "doc_overview"
);

overview.markdown +=
    "\n\n## Authentication update\n\n" +
    "JWT token expiration: `1d`.";

const fixture = {
    status: "done",
    commit_sha: headSha,
    changed_files: [authFile],
    code_map: nodes,
    documents: documents
};

const fixtureDir = path.join(__dirname, "fixtures");

fs.mkdirSync(fixtureDir, { recursive: true });

const output = path.join(
    fixtureDir,
    headSha + ".json"
);

if (fs.existsSync(output) &&
    !fs.existsSync(output + ".bak")) {
    fs.copyFileSync(output, output + ".bak");
}

fs.writeFileSync(
    output,
    JSON.stringify(fixture, null, 2),
    "utf8"
);

console.log("FIXTURE GENERATED");
console.log("Commit:", fixture.commit_sha);
console.log("Nodes:", nodes.length);
console.log("Documents:", documents.length);

for (const doc of documents) {
    console.log("-", doc.doc_id);
}

console.log("Token expiry:", "1d");
console.log("Saved:", output);
