const express = require('express');
const fs = require('fs');
const path = require('path');

const app = express();
app.use(express.json());

const PORT = process.env.MOCK_PORT || 3000;
const EXPECTED_API_KEY = process.env.MOCK_API_KEY || 'mock-api-key-example';

// Middleware kiểm tra header X-API-Key
function requireApiKey(req, res, next) {
  const apiKey = req.header('X-API-Key');
  if (!apiKey || apiKey !== EXPECTED_API_KEY) {
    return res.status(401).json({ error: 'Unauthorized: invalid or missing X-API-Key' });
  }
  return next();
}

// Endpoint kích hoạt phân tích repository
app.post('/api/v1/docs/analyze', requireApiKey, (req, res) => {
  const jobId = 'job-mock-001';
  return res.status(202).json({
    job_id: jobId,
    status: 'processing',
  });
});

// Endpoint lấy kết quả job (đọc từ result_1.json)
app.get('/api/v1/docs/jobs/:id', requireApiKey, (req, res) => {
  const resultPath = path.join(__dirname, 'result_1.json');
  const raw = fs.readFileSync(resultPath, 'utf-8');
  const data = JSON.parse(raw);

  return res.json({
    ...data,
    job_id: req.params.id,
    status: 'done',
  });
});

app.listen(PORT, () => {
  console.log(`Mock 2.1 server listening on http://localhost:${PORT}`);
});
