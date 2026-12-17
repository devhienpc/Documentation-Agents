import { useCallback, useEffect, useState } from 'react';
import { ApiError } from '../api/client';
import {
  fetchAdminUsers,
  updateAdminUserRole,
  updateAdminUserStatus,
  type AdminUserItem,
} from '../api/usersApi';
import { useAuth } from '../context/AuthContext';
import type { UserRole } from '../utils/authStorage';

const ROLES: readonly UserRole[] = ['VIEWER', 'DEV', 'ADMIN'] as const;

export default function AdminUsersPage() {
  const { user: currentUser } = useAuth();
  const [users, setUsers] = useState<AdminUserItem[]>([]);
  const [usingMock, setUsingMock] = useState<boolean>(false);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [actionMsg, setActionMsg] = useState<string | null>(null);
  const [busyUserId, setBusyUserId] = useState<number | null>(null);

  const loadUsers = useCallback(async () => {
    setIsLoading(true);
    setErrorMessage(null);
    try {
      const res = await fetchAdminUsers();
      setUsers(res.users);
      setUsingMock(res.usingMock);
    } catch (err) {
      setErrorMessage(
        err instanceof ApiError ? err.message : 'Không thể tải danh sách người dùng.'
      );
    } finally {
      setIsLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadUsers();
  }, [loadUsers]);

  const handleRoleChange = async (targetUser: AdminUserItem, nextRole: UserRole) => {
    if (targetUser.role === nextRole || busyUserId === targetUser.id) {
      return;
    }
    setBusyUserId(targetUser.id);
    setErrorMessage(null);
    setActionMsg(null);
    try {
      const updated = await updateAdminUserRole(targetUser.id, nextRole, usingMock);
      setUsers((prev) =>
        prev.map((u) =>
          u.id === targetUser.id ? updated ?? { ...u, role: nextRole } : u
        )
      );
      setActionMsg(`Đã đổi vai trò của "${targetUser.username}" thành ${nextRole}.`);
    } catch (err) {
      setErrorMessage(
        err instanceof ApiError ? err.message : 'Không thể đổi vai trò người dùng.'
      );
    } finally {
      setBusyUserId(null);
    }
  };

  const handleToggleEnabled = async (targetUser: AdminUserItem) => {
    if (busyUserId === targetUser.id) {
      return;
    }
    const nextEnabled = !targetUser.enabled;
    setBusyUserId(targetUser.id);
    setErrorMessage(null);
    setActionMsg(null);
    try {
      const updated = await updateAdminUserStatus(targetUser.id, nextEnabled, usingMock);
      setUsers((prev) =>
        prev.map((u) =>
          u.id === targetUser.id ? updated ?? { ...u, enabled: nextEnabled } : u
        )
      );
      setActionMsg(
        nextEnabled
          ? `Đã mở khóa tài khoản "${targetUser.username}".`
          : `Đã khóa tài khoản "${targetUser.username}".`
      );
    } catch (err) {
      setErrorMessage(
        err instanceof ApiError ? err.message : 'Không thể cập nhật trạng thái tài khoản.'
      );
    } finally {
      setBusyUserId(null);
    }
  };

  return (
    <div className="admin-users-page">
      <div className="admin-users-container">
        <header className="admin-users-header">
          <div>
            <h1 className="admin-users-title">Quản trị người dùng</h1>
            <p className="admin-users-subtitle">
              Quản lý danh sách tài khoản, phân quyền vai trò (VIEWER, DEV, ADMIN) và khóa/mở khóa
              truy cập.
            </p>
          </div>
          <button
            type="button"
            className="drift-refresh-btn"
            onClick={() => void loadUsers()}
            disabled={isLoading}
          >
            {isLoading ? 'Đang tải...' : 'Tải lại'}
          </button>
        </header>

        {usingMock && (
          <div className="admin-users-notice" role="status">
            Backend hiện tại chưa bật endpoint <code>/api/users</code> — đang hiển thị danh sách
            mẫu cục bộ để kiểm thử giao diện quản trị.
          </div>
        )}

        {errorMessage && (
          <div className="status-box status-box--error" role="alert" style={{ marginBottom: 16 }}>
            <strong className="status-box-title">Thao tác thất bại</strong>
            <p className="status-box-text">{errorMessage}</p>
          </div>
        )}

        {actionMsg && (
          <div className="admin-users-success" role="status">
            {actionMsg}
          </div>
        )}

        <div className="admin-users-table-wrap">
          {isLoading ? (
            <div style={{ padding: 20 }}>
              <div className="skeleton skeleton-line skeleton-line--title" />
              <div className="skeleton skeleton-line" />
              <div className="skeleton skeleton-line" />
            </div>
          ) : (
            <table className="admin-users-table">
              <thead>
                <tr>
                  <th>ID</th>
                  <th>Tên đăng nhập</th>
                  <th>Email</th>
                  <th>Vai trò</th>
                  <th>Trạng thái</th>
                  <th>Hành động</th>
                </tr>
              </thead>
              <tbody>
                {users.map((u) => {
                  const isSelf =
                    (currentUser?.id !== undefined && currentUser.id === u.id) ||
                    (currentUser?.username !== undefined && currentUser.username === u.username);
                  const isRowBusy = busyUserId === u.id;

                  return (
                    <tr key={u.id} className={!u.enabled ? 'is-locked' : undefined}>
                      <td className="is-mono">#{u.id}</td>
                      <td>
                        <span className="admin-user-username">{u.username}</span>
                        {isSelf && <span className="admin-self-tag">Bạn</span>}
                      </td>
                      <td className="is-mono">{u.email || '—'}</td>
                      <td>
                        <select
                          aria-label={`Vai trò của ${u.username}`}
                          className="admin-role-select"
                          value={u.role}
                          disabled={isRowBusy || isSelf}
                          onChange={(e) =>
                            void handleRoleChange(u, e.target.value as UserRole)
                          }
                        >
                          {ROLES.map((role) => (
                            <option key={role} value={role}>
                              {role}
                            </option>
                          ))}
                        </select>
                      </td>
                      <td>
                        <span
                          className={`admin-status-pill${
                            u.enabled ? ' is-active' : ' is-disabled'
                          }`}
                        >
                          {u.enabled ? 'Hoạt động' : 'Đã khóa'}
                        </span>
                      </td>
                      <td>
                        <button
                          type="button"
                          className={`admin-lock-btn${
                            u.enabled ? ' is-lock' : ' is-unlock'
                          }`}
                          disabled={isRowBusy || isSelf}
                          onClick={() => void handleToggleEnabled(u)}
                          title={
                            isSelf
                              ? 'Không thể tự khóa tài khoản đang đăng nhập'
                              : undefined
                          }
                        >
                          {isRowBusy
                            ? 'Đang xử lý...'
                            : u.enabled
                              ? 'Khóa tài khoản'
                              : 'Mở khóa'}
                        </button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          )}
        </div>
      </div>
    </div>
  );
}
