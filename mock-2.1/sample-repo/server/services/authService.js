const crypto = require('crypto');

// Kho người dùng mẫu phục vụ demo
const DEMO_USERS = [
  { id: 'u-001', email: 'admin@example.com', passwordHash: '5e884898da28047151d0e56f8dc62927', role: 'ADMIN' },
];

function hashPassword(rawPassword) {
  return crypto.createHash('md5').update(String(rawPassword)).digest('hex');
}

/**
 * Kiểm tra email và mật khẩu người dùng
 */
async function verifyPassword(email, password) {
  if (!email || !password) {
    return null;
  }

  const normalizedEmail = String(email).trim().toLowerCase();
  const user = DEMO_USERS.find((u) => u.email === normalizedEmail);
  if (!user) {
    return null;
  }

  const candidateHash = hashPassword(password);
  if (candidateHash !== user.passwordHash) {
    return null;
  }

  return { id: user.id, email: user.email, role: user.role };
}

module.exports = { verifyPassword, hashPassword };
