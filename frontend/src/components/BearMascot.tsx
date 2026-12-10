import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';

/**
 * Mascot Bear AI đứng cố định tại một vị trí ở góc dưới bên phải màn hình:
 * - Thoại "Bạn có chỗ nào không hiểu không?" hiện định kỳ (nhấp vào chuyển sang /chat).
 * - Có thể ẩn tạm thời và gọi lại bằng nút nhỏ ở góc màn hình.
 */
export default function BearMascot() {
  const navigate = useNavigate();
  const [speech, setSpeech] = useState<string | null>(null);
  const [isHidden, setIsHidden] = useState(false);

  // Chu kỳ thoại: nghỉ 10s -> hiện 3s -> tắt -> lặp lại
  useEffect(() => {
    let showTimer: number | undefined;
    let hideTimer: number | undefined;

    const scheduleNext = (delayMs: number) => {
      showTimer = window.setTimeout(() => {
        setSpeech('Bạn có chỗ nào không hiểu không?');
        hideTimer = window.setTimeout(() => {
          setSpeech(null);
          scheduleNext(10000);
        }, 3000);
      }, delayMs);
    };

    scheduleNext(10000);
    return () => {
      window.clearTimeout(showTimer);
      window.clearTimeout(hideTimer);
    };
  }, []);

  if (isHidden) {
    return (
      <button
        type="button"
        onClick={() => setIsHidden(false)}
        title="Hiện Bear AI"
        style={{
          position: 'fixed',
          right: '16px',
          bottom: '16px',
          zIndex: 9999,
          padding: '6px 12px',
          borderRadius: '999px',
          border: '1px solid #cbd5e1',
          background: '#0f172a',
          color: '#e2e8f0',
          fontSize: '12px',
          cursor: 'pointer',
          boxShadow: '0 6px 18px rgba(15, 23, 42, 0.25)',
        }}
      >
        Gọi Bear AI 🐻
      </button>
    );
  }

  return (
    <div
      style={{
        position: 'fixed',
        right: '20px',
        bottom: '16px',
        zIndex: 9999,
        display: 'flex',
        flexDirection: 'column',
        alignItems: 'flex-end',
      }}
      aria-live="polite"
    >
      <style>{`
        @keyframes bear-blink {
          0%, 92%, 100% { transform: scaleY(1); }
          96% { transform: scaleY(0.1); }
        }
        .bear-mascot-eye {
          transform-origin: center;
          animation: bear-blink 4s infinite;
        }
      `}</style>

      {speech && (
        <div
          onClick={() => navigate('/chat')}
          role="button"
          tabIndex={0}
          onKeyDown={(e) => {
            if (e.key === 'Enter' || e.key === ' ') {
              e.preventDefault();
              navigate('/chat');
            }
          }}
          title="Nhấp để chuyển sang khung chat Bear AI"
          style={{
            position: 'absolute',
            bottom: '84px',
            right: 0,
            background: '#0f172a',
            color: '#f8fafc',
            border: '1px solid #38bdf8',
            borderRadius: '14px',
            padding: '9px 12px',
            width: '235px',
            fontSize: '12.5px',
            lineHeight: 1.45,
            cursor: 'pointer',
            boxShadow: '0 12px 28px rgba(15, 23, 42, 0.35)',
          }}
        >
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '4px' }}>
            <span style={{ fontWeight: 600, color: '#7dd3fc' }}>Bear AI</span>
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                setSpeech(null);
              }}
              aria-label="Đóng thoại"
              style={{
                background: 'transparent',
                border: 'none',
                color: '#94a3b8',
                cursor: 'pointer',
                fontSize: '12px',
                padding: '0 2px',
              }}
            >
              ✕
            </button>
          </div>
          <div>{speech}</div>
          <div style={{ marginTop: '6px', display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
            <span style={{ fontSize: '11px', color: '#38bdf8' }}>Nhấp để mở Hỏi đáp →</span>
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                setIsHidden(true);
              }}
              style={{
                padding: '2px 7px',
                borderRadius: '6px',
                border: '1px solid #475569',
                background: 'transparent',
                color: '#cbd5e1',
                fontSize: '11px',
                cursor: 'pointer',
              }}
            >
              Ẩn
            </button>
          </div>
        </div>
      )}

      <button
        type="button"
        onClick={() => navigate('/chat')}
        title="Nhấp để chuyển sang khung chat Bear AI"
        aria-label="Bear AI"
        style={{
          background: 'transparent',
          border: 'none',
          padding: 0,
          cursor: 'pointer',
        }}
      >
        <svg
          width="68"
          height="76"
          viewBox="0 0 80 90"
          fill="none"
          xmlns="http://www.w3.org/2000/svg"
          style={{
            filter: 'drop-shadow(0 8px 14px rgba(15, 23, 42, 0.3))',
          }}
        >
          {/* Tai */}
          <circle cx="22" cy="22" r="9" fill="#1e293b" />
          <circle cx="22" cy="22" r="4.5" fill="#5eead4" />
          <circle cx="58" cy="22" r="9" fill="#1e293b" />
          <circle cx="58" cy="22" r="4.5" fill="#5eead4" />

          {/* Tay */}
          <path d="M24 52 Q12 58 18 66" stroke="#1e293b" strokeWidth="8" strokeLinecap="round" />
          <path d="M56 52 Q68 46 64 38" stroke="#1e293b" strokeWidth="8" strokeLinecap="round" />

          {/* Chân */}
          <ellipse cx="30" cy="76" rx="8" ry="6" fill="#0f172a" />
          <ellipse cx="50" cy="76" rx="8" ry="6" fill="#0f172a" />

          {/* Thân gấu */}
          <ellipse cx="40" cy="58" rx="19" ry="18" fill="#1e293b" />
          <ellipse cx="40" cy="60" rx="11" ry="11" fill="#334155" />

          {/* Đầu gấu */}
          <ellipse cx="40" cy="34" rx="22" ry="19" fill="#1e293b" />

          {/* Má hồng */}
          <ellipse cx="25" cy="38" rx="4.2" ry="2.6" fill="#fb7185" opacity="0.85" />
          <ellipse cx="55" cy="38" rx="4.2" ry="2.6" fill="#fb7185" opacity="0.85" />

          {/* Mắt */}
          <g className="bear-mascot-eye">
            <circle cx="31" cy="32" r="3" fill="#f8fafc" />
            <circle cx="31.8" cy="31.5" r="1.2" fill="#0f172a" />
            <circle cx="49" cy="32" r="3" fill="#f8fafc" />
            <circle cx="49.8" cy="31.5" r="1.2" fill="#0f172a" />
          </g>

          {/* Mũi & miệng */}
          <ellipse cx="40" cy="37" rx="3.2" ry="2.2" fill="#0f172a" />
          <path d="M36 41 Q40 45 44 41" stroke="#cbd5e1" strokeWidth="1.8" strokeLinecap="round" />

          {/* Khăn quàng cổ xanh ngọc */}
          <path d="M24 47 Q40 53 56 47" stroke="#2dd4bf" strokeWidth="5.5" strokeLinecap="round" />
          <circle cx="40" cy="52" r="4" fill="#38bdf8" />
        </svg>
      </button>
    </div>
  );
}
