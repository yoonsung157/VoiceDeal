import { useEffect, useRef } from 'react';
import type { VoiceSession } from './session';

/** 누르는 동안 녹음하는 버튼과 취소 버튼. 포인터·키보드 입력과 화면 이탈 시 취소를 한곳에서 처리한다. */
export function PushToTalk({ session, busy, recording, disabled, onBegin, label = '누르고 말하기' }: {
  session: VoiceSession; busy: boolean; recording: boolean; disabled: boolean; onBegin: () => void; label?: string;
}) {
  const held = useRef<number | 'keyboard' | null>(null);
  const cancel = () => { held.current = null; session.cancel(); };
  // 바깥에서 세션을 취소해도 다음 누름을 받을 수 있게 한다.
  useEffect(() => { if (!busy) held.current = null; }, [busy]);
  // 쉬는 중에 창을 벗어나면 취소할 것이 없으므로 '취소됨'을 띄우지 않는다.
  const active = useRef(busy);
  active.current = busy;
  useEffect(() => {
    // 누른 직후 아직 다시 그리기 전에 권한 창이 떠도 취소되도록 held도 함께 본다.
    const loseFocus = () => { const pressed = held.current !== null; held.current = null; if (pressed || active.current) session.cancel(); };
    const hide = () => { if (document.hidden) loseFocus(); };
    window.addEventListener('blur', loseFocus);
    window.addEventListener('pagehide', loseFocus);
    document.addEventListener('visibilitychange', hide);
    return () => {
      window.removeEventListener('blur', loseFocus);
      window.removeEventListener('pagehide', loseFocus);
      document.removeEventListener('visibilitychange', hide);
      loseFocus();
    };
  }, [session]);
  const release = () => { held.current = null; void session.finish(); };
  return <div className="voice-actions">
    <button type="button" className={`ptt ${recording ? 'recording' : ''}`} disabled={disabled}
      aria-label="누르는 동안 말하기" aria-pressed={recording}
      onPointerDown={(event) => {
        if (event.button !== 0 || held.current !== null || busy) return;
        event.preventDefault(); event.currentTarget.focus();
        event.currentTarget.setPointerCapture(event.pointerId); held.current = event.pointerId; onBegin();
      }}
      onPointerUp={(event) => { if (held.current === event.pointerId) release(); }}
      onPointerCancel={cancel}
      onLostPointerCapture={(event) => { if (held.current === event.pointerId) cancel(); }}
      onKeyDown={(event) => {
        if (event.key === 'Escape') { cancel(); return; }
        if (event.key !== ' ' && event.key !== 'Enter') return;
        event.preventDefault();
        if (event.repeat || held.current !== null || busy) return;
        held.current = 'keyboard'; onBegin();
      }}
      onKeyUp={(event) => {
        if ((event.key === ' ' || event.key === 'Enter') && held.current === 'keyboard') { event.preventDefault(); release(); }
      }}
      onBlur={() => { if (held.current !== null) cancel(); }}
      onContextMenu={(event) => event.preventDefault()}>{label}</button>
    <button type="button" className="cancel" disabled={!busy} onClick={cancel}>취소</button>
  </div>;
}
