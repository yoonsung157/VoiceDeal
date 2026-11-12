import { useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { ContinuousListener, IDLE_MS } from './continuous';
import type { ListenState } from './continuous';
import type { VoiceSession } from './session';
import { playSound, sound } from '../../shared/sound/engine';

/**
 * 누르는 동안 녹음하는 버튼과 취소 버튼, 상시 듣기 켜기/끄기. 포인터·키보드 입력과 화면 이탈 시 취소를 한곳에서 처리한다.
 * 상시 듣기(onHeard가 있고 canListen일 때)는 들은 문장을 onHeard로 바로 넘긴다. 켜 있는 동안 누르고 말하기는 쉰다(마이크 하나).
 * 받을 수 없는 때(disabled) 들린 문장은 적용하지 않고 무시했다고만 알린다. 화면을 떠나거나 게임 화면을 나가면 꺼진다.
 * autoListen(설정 "음성 계속 켜두기")이면 화면에 들어오자마자 켜고, 말이 없어도 끄지 않으며, 다른 탭에 갔다 돌아오면 다시 켠다.
 * 그 화면에서 직접 끄면 그 화면을 떠날 때까지는 다시 켜지 않는다.
 */
export function PushToTalk({ session, busy, recording, disabled, onBegin, label = '누르고 말하기', onHeard, onSpeechStart, canListen = false, onListenChange, autoListen = false }: {
  session: VoiceSession; busy: boolean; recording: boolean; disabled: boolean; onBegin: () => void; label?: string;
  onHeard?: (transcript: string) => void; onSpeechStart?: () => void; canListen?: boolean; onListenChange?: (on: boolean) => void; autoListen?: boolean;
}) {
  const [listen, setListen] = useState<ListenState>({ on: false });
  const [ignored, setIgnored] = useState<string | null>(null);
  // 리스너 콜백은 처음 렌더의 것이라 최신 disabled·onHeard·onSpeechStart를 ref로 본다.
  const latest = useRef({ disabled, onHeard, onSpeechStart });
  latest.current = { disabled, onHeard, onSpeechStart };
  const [listener] = useState(() => new ContinuousListener((transcript) => {
    if (latest.current.disabled) { setIgnored(transcript); return; }
    setIgnored(null);
    latest.current.onHeard?.(transcript);
  }, setListen, undefined, undefined, () => latest.current.onSpeechStart?.()));
  useEffect(() => {
    const hide = () => { if (document.hidden) listener.stop('화면을 떠나 상시 듣기를 껐어요.'); };
    const leave = () => listener.stop();
    document.addEventListener('visibilitychange', hide);
    window.addEventListener('pagehide', leave);
    return () => { document.removeEventListener('visibilitychange', hide); window.removeEventListener('pagehide', leave); listener.stop(); };
  }, [listener]);
  useEffect(() => { if (!canListen) listener.stop(); }, [canListen, listener]);
  // 음성 계속 켜두기: 들어오면 켜고, 탭을 옮겼다 돌아오면 다시 켠다. 직접 끈 화면에서는 다시 켜지 않는다.
  const userStopped = useRef(false);
  useEffect(() => {
    listener.setIdleLimit(autoListen ? null : IDLE_MS);
    if (!autoListen || !onHeard || !canListen) return;
    const resume = () => { if (!document.hidden && !userStopped.current && !listener.listening) { session.cancel(); listener.start(); } };
    resume();
    document.addEventListener('visibilitychange', resume);
    return () => document.removeEventListener('visibilitychange', resume);
  }, [autoListen, canListen, listener, session, onHeard === undefined]);
  // 상시 듣기가 켜져 있는 동안 효과음은 절반 크기로(마이크에 덜 들어가게). 켜고 끌 때 신호를 낸다.
  const wasListening = useRef(false);
  useEffect(() => { onListenChange?.(listen.on); }, [listen.on]);
  useEffect(() => {
    sound.setListening(listen.on);
    if (listen.on !== wasListening.current) playSound(listen.on ? 'listenOn' : 'listenOff');
    wasListening.current = listen.on;
  }, [listen.on]);
  useEffect(() => () => sound.setListening(false), []);
  const cancel = () => session.cancel();
  return <div className="voice-actions">
    <PttButton session={session} busy={busy} recording={recording} disabled={disabled || listen.on} onBegin={onBegin} label={label} />
    <button type="button" className="cancel" disabled={!busy} onClick={cancel}>취소</button>
    {onHeard && canListen && <button type="button" className={`listen-toggle${listen.on ? ' on' : ''}`} aria-pressed={listen.on} disabled={busy}
      onClick={() => { setIgnored(null); if (listen.on) { userStopped.current = true; listener.stop(); } else { userStopped.current = false; session.cancel(); listener.start(); } }}>
      {listen.on ? '● 상시 듣기 끄기' : '상시 듣기 켜기'}</button>}
    {onHeard && listen.on && <p className="voice-help listen-status" role="status">{autoListen ? '음성 계속 켜두기 중 · 말하면 바로 보내요 · ⚙ 설정에서 끌 수 있어요' : '상시 듣는 중 · 말하면 바로 보내요 · 5분 동안 말이 없거나 화면을 떠나면 꺼져요'}
      {ignored && <><br />“{ignored}” — 지금은 받을 수 없는 때라 적용하지 않았어요.</>}</p>}
    {onHeard && !listen.on && listen.message && <p className="voice-help listen-status" role="status">{listen.message}</p>}
  </div>;
}

/**
 * 누르는 동안 녹음하는 버튼 하나. 음성 칸과, 음성 칸이 화면 밖일 때 뜨는 작은 말하기 버튼(GameVoice)이 같이 쓴다.
 * 누름·뗌·키보드·포인터 놓침·창 이탈 때 취소를 한곳에서 처리한다.
 */
export function PttButton({ session, busy, recording, disabled, onBegin, label, className, ariaLabel = '누르는 동안 말하기' }: {
  session: VoiceSession; busy: boolean; recording: boolean; disabled: boolean; onBegin: () => void; label: ReactNode; className?: string; ariaLabel?: string;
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
  return <button type="button" className={`ptt${className ? ` ${className}` : ''}${recording ? ' recording' : ''}`} disabled={disabled}
      aria-label={ariaLabel} aria-pressed={recording}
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
      onContextMenu={(event) => event.preventDefault()}>{label}</button>;
}
