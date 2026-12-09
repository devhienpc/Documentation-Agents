const express = require('express');
const router = express.Router();
const { verifyPassword } = require('../services/authService');
const { signAccessToken } = require('../utils/jwt');

/**
 * POST /api/auth/login - Xác thực người dùng và cấp JWT token
 */
async function loginHandler(req, res) {
  try {
    const { email, password } = req.body || {};
    if (!email || !password) {
      return res.status(400).json({ error: 'Thiếu email hoặc mật khẩu' });
    }

    const user = await verifyPassword(email, password);
    if (!user) {
      return res.status(401).json({ error: 'Sai thông tin đăng nhập' });
    }

    const accessToken = signAccessToken({ id: user.id, role: user.role });
    return res.json({ access_token: accessToken, token_type: 'Bearer' });
  } catch (err) {
    console.error('Login error:', err);
    return res.status(500).json({ error: 'Lỗi hệ thống khi đăng nhập' });
  }
}

router.post('/login', loginHandler);

module.exports = { router, loginHandler };
