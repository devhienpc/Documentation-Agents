import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';

type BearMode = 'roam' | 'swing-up' | 'freefall' | 'fallen' | 'getup';

/**
 * Mascot chú gấu tương tác theo thanh cuộn chính của trang web:
 * - Không cuộn: đi dạo qua lại ở mép dưới; thoại "Bạn có chỗ nào không hiểu không?" hiện 3s rồi nghỉ 10s (nhấp vào chuyển sang /chat).
 * - Cuộn lên: đu dây lên; nếu dừng cuộn quá 5s sẽ tự đứt dây rơi xuống, té ngã rồi đứng dậy.
 * - Cuộn xuống: delay 1s rồi rơi tự do xuống sàn, té ngã rồi đứng dậy.
 */
export default function BearMascot() {
  const navigate = useNavigate();
  const [pos, setPos] = useState<{ x: number; y: number }>(() => ({
    x: typeof window !== 'undefined' ? Math.max(24, window.innerWidth - 110) : 300,
    y: typeof window !== 'undefined' ? Math.max(80, window.innerHeight - 92) : 500,
  }));
  const [dir, setDir] = useState<'left' | 'right'>('left');
  const [mode, setMode] = useState<BearMode>('roam');
  const [speech, setSpeech] = useState<string | null>(null);
  const [isHidden, setIsHidden] = useState(false);

  const dirRef = useRef<'left' | 'right'>('left');
  const modeRef = useRef<BearMode>('roam');
  const posRef = useRef(pos);
  const velocityYRef = useRef(0);
  const lastScrollRef = useRef(0);
  const ropeBreakTimerRef = useRef<number | undefined>(undefined);
  const fallDelayTimerRef = useRef<number | undefined>(undefined);
  const phaseTimerRef = useRef<number | undefined>(undefined);

  useEffect(() => {
    posRef.current = pos;
  }, [pos]);

  const triggerFreefallSequence = () => {
    if (modeRef.current === 'freefall' || modeRef.current === 'fallen' || modeRef.current === 'getup') {
      return;
    }
    velocityYRef.current = 0;
    modeRef.current = 'freefall';
    setMode('freefall');
  };

  // Vòng lặp vật lý: đi dạo (roam) và rơi tự do (freefall -> fallen -> getup -> roam)
  useEffect(() => {
    let rafId = 0;

    const tick = () => {
      const floorY = Math.max(80, window.innerHeight - 92);
      const maxX = Math.max(24, window.innerWidth - 96);

      if (modeRef.current === 'roam') {
        setPos((prev) => {
          const speed = 1.1;
          let nextX = dirRef.current === 'right' ? prev.x + speed : prev.x - speed;
          if (nextX >= maxX) {
            nextX = maxX;
            dirRef.current = 'left';
            setDir('left');
          } else if (nextX <= 20) {
            nextX = 20;
            dirRef.current = 'right';
            setDir('right');
          }
          return { x: nextX, y: floorY };
        });
      } else if (modeRef.current === 'freefall') {
        const nextVy = Math.min(22, velocityYRef.current + 0.95);
        velocityYRef.current = nextVy;
        const nextY = posRef.current.y + nextVy;

        if (nextY >= floorY) {
          velocityYRef.current = 0;
          setPos((prev) => ({ ...prev, y: floorY }));
          modeRef.current = 'fallen';
          setMode('fallen');

          window.clearTimeout(phaseTimerRef.current);
          phaseTimerRef.current = window.setTimeout(() => {
            modeRef.current = 'getup';
            setMode('getup');
            phaseTimerRef.current = window.setTimeout(() => {
              modeRef.current = 'roam';
              setMode('roam');
            }, 550);
          }, 650);
        } else {
          setPos((prev) => ({ ...prev, y: nextY }));
        }
      }

      rafId = requestAnimationFrame(tick);
    };

    rafId = requestAnimationFrame(tick);
    return () => {
      cancelAnimationFrame(rafId);
      window.clearTimeout(phaseTimerRef.current);
    };
  }, []);

  // Chỉ lắng nghe thanh scroll chính của trang web (bỏ qua scroll bên trong CodeViewer)
  useEffect(() => {
    const handleScroll = (event: Event) => {
      const target = event.target;
      if (target instanceof Element && target.closest('.code-viewer, .code-viewer-body')) {
        return;
      }

      let currentScroll = 0;
      let ratio = 0;

      if (target === document || target === window) {
        currentScroll = window.scrollY;
        const maxWin = document.documentElement.scrollHeight - window.innerHeight;
        ratio = maxWin > 0 ? currentScroll / maxWin : 0;
      } else if (
        target instanceof HTMLElement &&
        (target.classList.contains('docs-main-scroll') || target.classList.contains('app-main'))
      ) {
        currentScroll = target.scrollTop;
        const maxInner = target.scrollHeight - target.clientHeight;
        ratio = maxInner > 0 ? currentScroll / maxInner : 0;
      } else {
        return;
      }

      const delta = currentScroll - lastScrollRef.current;
      lastScrollRef.current = currentScroll;
      if (Math.abs(delta) <= 1) {
        return;
      }

      const minY = 72;
      const floorY = Math.max(minY + 40, window.innerHeight - 92);
      const clampedRatio = Math.min(1, Math.max(0, ratio));

      if (delta < 0) {
        // Scroll lên: đu dây lên và tự đứt dây rơi xuống nếu dừng quá 5s
        window.clearTimeout(fallDelayTimerRef.current);
        window.clearTimeout(ropeBreakTimerRef.current);
        window.clearTimeout(phaseTimerRef.current);

        modeRef.current = 'swing-up';
        setMode('swing-up');
        const targetY = minY + clampedRatio * (floorY - minY);
        setPos((prev) => ({ ...prev, y: targetY }));

        ropeBreakTimerRef.current = window.setTimeout(() => {
          if (modeRef.current === 'swing-up') {
            triggerFreefallSequence();
          }
        }, 5000);
      } else {
        // Scroll xuống: delay 1s rồi rơi tự do xuống sàn
        window.clearTimeout(ropeBreakTimerRef.current);
        window.clearTimeout(fallDelayTimerRef.current);
        fallDelayTimerRef.current = window.setTimeout(() => {
          if (posRef.current.y < floorY - 4 || modeRef.current === 'swing-up') {
            triggerFreefallSequence();
          } else {
            setPos((prev) => ({ ...prev, y: Math.max(minY, floorY - 70) }));
            triggerFreefallSequence();
          }
        }, 1000);
      }
    };

    window.addEventListener('scroll', handleScroll, { passive: true, capture: true });
    return () => {
      window.removeEventListener('scroll', handleScroll, { capture: true });
      window.clearTimeout(ropeBreakTimerRef.current);
      window.clearTimeout(fallDelayTimerRef.current);
    };
  }, []);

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

  const anchorX = pos.x + 34;
  const isSwingingUp = mode === 'swing-up';
  const isFallen = mode === 'fallen';
  const isGetup = mode === 'getup';
  const isFreefall = mode === 'freefall';

  const getBearAnimation = () => {
    if (isSwingingUp) return 'bear-swing 0.7s ease-in-out infinite';
    if (isFreefall) return 'bear-freefall 0.3s ease-in-out infinite';
    if (isFallen) return 'bear-fallen 0.65s ease-out forwards';
    if (isGetup) return 'bear-getup 0.55s ease-out forwards';
    return 'bear-walk-bob 0.65s ease-in-out infinite';
  };

  return (
    <div
      style={{
        position: 'fixed',
        inset: 0,
        pointerEvents: 'none',
        zIndex: 9999,
      }}
      aria-live="polite"
    >
      <style>{`
        @keyframes bear-walk-bob {
          0%, 100% { transform: translateY(0px) rotate(-1.5deg); }
          50% { transform: translateY(-4px) rotate(1.5deg); }
        }
        @keyframes bear-swing {
          0%, 100% { transform: rotate(-6deg); }
          50% { transform: rotate(6deg); }
        }
        @keyframes bear-freefall {
          0%, 100% { transform: rotate(-10deg) scaleY(1.06); }
          50% { transform: rotate(10deg) scaleY(1.06); }
        }
        @keyframes bear-fallen {
          0% { transform: translateY(-6px) rotate(0deg) scale(1.08, 0.9); }
          40% { transform: translateY(8px) rotate(82deg) scale(1.05, 0.95); }
          75% { transform: translateY(6px) rotate(72deg); }
          100% { transform: translateY(8px) rotate(78deg); }
        }
        @keyframes bear-getup {
          0% { transform: translateY(8px) rotate(78deg); }
          60% { transform: translateY(-4px) rotate(-8deg); }
          100% { transform: translateY(0px) rotate(0deg); }
        }
        @keyframes bear-blink {
          0%, 92%, 100% { transform: scaleY(1); }
          96% { transform: scaleY(0.1); }
        }
        .bear-mascot-eye {
          transform-origin: center;
          animation: bear-blink 4s infinite;
        }
      `}</style>

      {/* Dây neo từ mép trên khi đang đu dây lên */}
      {isSwingingUp && (
        <div
          style={{
            position: 'fixed',
            left: `${anchorX}px`,
            top: 0,
            width: '3px',
            height: `${Math.max(12, pos.y + 14)}px`,
            background: 'linear-gradient(180deg, #94a3b8 0%, #38bdf8 100%)',
            borderRadius: '2px',
            boxShadow: '0 0 8px rgba(56, 189, 248, 0.55)',
          }}
        />
      )}

      {/* Chú gấu + bong bóng thoại */}
      <div
        style={{
          position: 'fixed',
          left: `${pos.x}px`,
          top: `${pos.y}px`,
          pointerEvents: 'auto',
          display: 'flex',
          flexDirection: 'column',
          alignItems: pos.x > window.innerWidth / 2 ? 'flex-end' : 'flex-start',
        }}
      >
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
            title="Nhấp để chuyển sang khung chat hỏi đáp"
            style={{
              position: 'absolute',
              bottom: '84px',
              ...(pos.x > window.innerWidth / 2 ? { right: 0 } : { left: 0 }),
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
          title="Nhấp để chuyển sang khung chat hỏi đáp"
          aria-label="Bear AI"
          style={{
            background: 'transparent',
            border: 'none',
            padding: 0,
            cursor: 'pointer',
            transformOrigin: isSwingingUp ? 'top center' : 'center bottom',
            animation: getBearAnimation(),
          }}
        >
          <svg
            width="68"
            height="76"
            viewBox="0 0 80 90"
            fill="none"
            xmlns="http://www.w3.org/2000/svg"
            style={{
              transform: dir === 'left' ? 'scaleX(-1)' : 'scaleX(1)',
              filter: 'drop-shadow(0 8px 14px rgba(15, 23, 42, 0.3))',
            }}
          >
            {/* Tai */}
            <circle cx="22" cy="22" r="9" fill="#1e293b" />
            <circle cx="22" cy="22" r="4.5" fill="#5eead4" />
            <circle cx="58" cy="22" r="9" fill="#1e293b" />
            <circle cx="58" cy="22" r="4.5" fill="#5eead4" />

            {/* Tay */}
            {isSwingingUp ? (
              <>
                <path d="M30 48 Q22 30 38 8" stroke="#1e293b" strokeWidth="9" strokeLinecap="round" />
                <path d="M54 50 Q66 56 62 64" stroke="#1e293b" strokeWidth="8" strokeLinecap="round" />
              </>
            ) : isFreefall ? (
              <>
                <path d="M24 46 Q10 30 14 18" stroke="#1e293b" strokeWidth="8" strokeLinecap="round" />
                <path d="M56 46 Q70 30 66 18" stroke="#1e293b" strokeWidth="8" strokeLinecap="round" />
              </>
            ) : (
              <>
                <path d="M24 52 Q12 58 18 66" stroke="#1e293b" strokeWidth="8" strokeLinecap="round" />
                <path d="M56 52 Q68 46 64 38" stroke="#1e293b" strokeWidth="8" strokeLinecap="round" />
              </>
            )}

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
            {isFallen ? (
              <>
                <path d="M28 30 L34 34 M34 30 L28 34" stroke="#f8fafc" strokeWidth="2" strokeLinecap="round" />
                <path d="M46 30 L52 34 M52 30 L46 34" stroke="#f8fafc" strokeWidth="2" strokeLinecap="round" />
              </>
            ) : (
              <g className="bear-mascot-eye">
                <circle cx="31" cy="32" r="3" fill="#f8fafc" />
                <circle cx="31.8" cy="31.5" r="1.2" fill="#0f172a" />
                <circle cx="49" cy="32" r="3" fill="#f8fafc" />
                <circle cx="49.8" cy="31.5" r="1.2" fill="#0f172a" />
              </g>
            )}

            {/* Mũi & miệng */}
            <ellipse cx="40" cy="37" rx="3.2" ry="2.2" fill="#0f172a" />
            <path d="M36 41 Q40 45 44 41" stroke="#cbd5e1" strokeWidth="1.8" strokeLinecap="round" />

            {/* Khăn quàng cổ xanh ngọc */}
            <path d="M24 47 Q40 53 56 47" stroke="#2dd4bf" strokeWidth="5.5" strokeLinecap="round" />
            <circle cx="40" cy="52" r="4" fill="#38bdf8" />
          </svg>
        </button>
      </div>
    </div>
  );
}
