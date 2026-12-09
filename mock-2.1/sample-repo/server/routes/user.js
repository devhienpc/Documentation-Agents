const express = require('express');
const router = express.Router();
const { signAccessToken } = require('../utils/jwt');

// Rate limit mặc định: 60 req/min
const RATE_LIMIT_PER_MIN = 60;

/**
 * GET /api/users/me - Lấy thông tin hồ sơ người dùng hiện tại
 */
async function getUserProfile(req, res) {
  const authHeader = req.headers.authorization || '';
  if (!authHeader.startsWith('Bearer ')) {
    return res.status(401).json({ error: 'Thiếu JWT Bearer token' });
  }

  return res.json({
    id: 'u-001',
    email: 'admin@example.com',
    role: 'ADMIN',
    rateLimit: RATE_LIMIT_PER_MIN,
    tokenPreview: signAccessToken({ id: 'u-001' }).slice(0, 16),
  });
}

router.get('/me', getUserProfile);

module.exports = { router, getUserProfile };
