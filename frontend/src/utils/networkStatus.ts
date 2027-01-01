import { useEffect, useState } from 'react';

export interface NetworkStatusSnapshot {
  isOffline: boolean;
  browserOnline: boolean;
  lastCheckedAt: number | null;
}

type NetworkListener = (snapshot: NetworkStatusSnapshot) => void;

const listeners = new Set<NetworkListener>();

let browserOnline =
  typeof navigator !== 'undefined' && typeof navigator.onLine === 'boolean'
    ? navigator.onLine
    : true;
let verifiedOffline = !browserOnline;
let lastCheckedAt: number | null = null;
let listenersAttached = false;

function getSnapshot(): NetworkStatusSnapshot {
  return {
    isOffline: !browserOnline || verifiedOffline,
    browserOnline,
    lastCheckedAt,
  };
}

function emit(): void {
  const snapshot = getSnapshot();
  listeners.forEach((listener) => {
    try {
      listener(snapshot);
    } catch {
      // Bỏ qua lỗi từ subscriber
    }
  });
}

function handleBrowserOnline(): void {
  browserOnline = true;
  verifiedOffline = false;
  lastCheckedAt = Date.now();
  emit();
}

function handleBrowserOffline(): void {
  browserOnline = false;
  verifiedOffline = true;
  lastCheckedAt = Date.now();
  emit();
}

/**
 * Gắn listener sự kiện online/offline của trình duyệt một lần duy nhất.
 */
export function ensureNetworkListeners(): void {
  if (listenersAttached || typeof window === 'undefined') {
    return;
  }
  listenersAttached = true;
  browserOnline =
    typeof navigator !== 'undefined' && typeof navigator.onLine === 'boolean'
      ? navigator.onLine
      : true;
  verifiedOffline = !browserOnline;
  window.addEventListener('online', handleBrowserOnline);
  window.addEventListener('offline', handleBrowserOffline);
}

/**
 * Gọi khi bất kỳ request HTTP nào nhận được phản hồi từ server (kể cả 4xx/5xx):
 * xác nhận kết nối thực tế đang thông suốt, tự động ẩn banner offline.
 */
export function reportApiReachable(): void {
  ensureNetworkListeners();
  const prevOffline = getSnapshot().isOffline;
  browserOnline =
    typeof navigator !== 'undefined' && typeof navigator.onLine === 'boolean'
      ? navigator.onLine || true
      : true;
  verifiedOffline = false;
  lastCheckedAt = Date.now();
  if (prevOffline) {
    emit();
  }
}

/**
 * Gọi khi fetch() thất bại hoàn toàn ở tầng mạng (không nhận được phản hồi, không phải timeout/abort):
 * kết hợp trạng thái trình duyệt để phát hiện mất mạng thực tế.
 */
export function reportNetworkFailure(): void {
  ensureNetworkListeners();
  const prevOffline = getSnapshot().isOffline;
  if (typeof navigator !== 'undefined' && typeof navigator.onLine === 'boolean') {
    browserOnline = navigator.onLine;
  }
  verifiedOffline = true;
  lastCheckedAt = Date.now();
  if (!prevOffline || verifiedOffline) {
    emit();
  }
}

export function isCurrentlyOffline(): boolean {
  ensureNetworkListeners();
  return getSnapshot().isOffline;
}

export function subscribeNetworkStatus(listener: NetworkListener): () => void {
  ensureNetworkListeners();
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/**
 * Reset trạng thái mạng nội bộ (chỉ dùng cho unit test).
 */
export function resetNetworkStatusForTests(online = true): void {
  browserOnline = online;
  verifiedOffline = !online;
  lastCheckedAt = null;
  emit();
}

/**
 * React hook theo dõi trạng thái offline kết hợp giữa navigator.onLine và kết quả API thực tế.
 */
export function useNetworkStatus(): NetworkStatusSnapshot {
  const [snapshot, setSnapshot] = useState<NetworkStatusSnapshot>(() => {
    ensureNetworkListeners();
    return getSnapshot();
  });

  useEffect(() => {
    setSnapshot(getSnapshot());
    return subscribeNetworkStatus(setSnapshot);
  }, []);

  return snapshot;
}
