
const express = require('express');
const fs = require('fs');
const path = require('path');
const { randomUUID } = require('crypto');

const app = express();
app.use(express.json());

app.get('/health', (_req, res) => {
  res.json({ status: 'ok' });
});

const PORT = Number(process.env.MOCK_PORT ?? 3000);
const JOB_HTTP_FAILURE = Number(process.env.MOCK_JOB_HTTP_FAILURE);
const JOB_PROCESSING_POLLS = Number(process.env.MOCK_JOB_PROCESSING_POLLS ?? 0);
const JOB_RETRY_AFTER = process.env.MOCK_JOB_RETRY_AFTER ?? '0';

const EXPECTED_API_KEY =
  process.env.MOCK_API_KEY || 'mock-api-key-example';

const jobs = new Map();

const BASE_SHA =
  '58629bb3d8713716511c1c59263c3f8c86816474';

function requireApiKey(req, res, next) {
  const apiKey = req.header('X-API-Key');

  if (!apiKey || apiKey !== EXPECTED_API_KEY) {
    return res.status(401).json({
      error: 'Unauthorized: invalid or missing X-API-Key'
    });
  }

  return next();
}

function readResult(filePath) {
  return JSON.parse(
    fs.readFileSync(filePath, 'utf-8')
  );
}

app.post('/api/v1/docs/analyze', requireApiKey, (req, res) => {
  const {
    repo_url,
    branch,
    commit_sha,
    changed_files
  } = req.body || {};

  if (commit_sha != null &&
      (typeof commit_sha !== 'string' ||
       !/^[a-fA-F0-9]{40}$/.test(commit_sha))) {
    return res.status(400).json({
      error: 'Invalid commit_sha'
    });
  }

  if (changed_files != null &&
      (!Array.isArray(changed_files) ||
       changed_files.some(file =>
         typeof file !== 'string' || !file.trim()
       ))) {
    return res.status(400).json({
      error: 'Invalid changed_files'
    });
  }

  const effectiveSha = commit_sha
    ? commit_sha.toLowerCase()
    : BASE_SHA;

  const incremental =
      Array.isArray(changed_files) &&
      changed_files.length > 0;

  if (incremental && !commit_sha) {
    return res.status(400).json({
      error: 'Incremental analysis requires commit_sha'
    });
  }

  const resultPath =
    !incremental && effectiveSha === BASE_SHA
      ? path.join(__dirname, 'result_1.json')
      : path.join(
          __dirname,
          'fixtures',
          `${effectiveSha}.json`
        );

  if (!fs.existsSync(resultPath)) {
    return res.status(422).json({
      error: 'Mock fixture not found',
      commit_sha: effectiveSha
    });
  }

  try {
    const data = readResult(resultPath);

    if (data.commit_sha !== effectiveSha) {
      return res.status(422).json({
        error: 'Fixture commit_sha mismatch'
      });
    }

    if (incremental) {
      const expectedFiles = data.changed_files;

      if (changed_files.length > 0 && (!Array.isArray(expectedFiles) ||
          JSON.stringify([...expectedFiles].sort()) !==
          JSON.stringify([...changed_files].sort()))) {
        return res.status(422).json({
          error: 'Fixture changed_files mismatch'
        });
      }
    }

    const jobId = `job-mock-${randomUUID()}`;

    jobs.set(jobId, {
      repo_url,
      branch,
      commit_sha: effectiveSha,
      changed_files: changed_files || [],
      result: data
    });

    console.log('[Mock 2.1] Analyze request:', {
      job_id: jobId,
      repo_url,
      branch,
      commit_sha: effectiveSha,
      changed_files
    });

    return res.status(202).json({
      job_id: jobId,
      status: 'processing'
    });

  } catch (error) {
    console.error(error);

    return res.status(500).json({
      error: 'Cannot read mock fixture'
    });
  }
});

app.get('/api/v1/docs/jobs/:id', requireApiKey, (req, res) => {
  const job = jobs.get(req.params.id);

  if (!job) {
    return res.status(404).json({
      error: 'Job not found'
    });
  }
  if (JOB_HTTP_FAILURE === 429 || JOB_HTTP_FAILURE === 503) {
    job.pollCount = (job.pollCount ?? 0) + 1;
    if (job.pollCount <= JOB_PROCESSING_POLLS) {
      return res.json({ job_id: req.params.id, status: 'processing', progress: { percent: 25 } });
    }
    console.log(`Mock job ${req.params.id} HTTP ${JOB_HTTP_FAILURE}`);
    return res.set('Retry-After', JOB_RETRY_AFTER).status(JOB_HTTP_FAILURE)
      .json({ error: 'Simulated upstream failure' });
  }

  return res.json({
    ...job.result,
    job_id: req.params.id,
    status: 'done'
  });
});

const server = app.listen(PORT, () => {
  console.log(
    `Mock 2.1 server listening on http://localhost:${server.address().port}`
  );
});
