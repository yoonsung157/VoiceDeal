import { useContext, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { PttButton, PushToTalk } from './PushToTalk';
import { BrowserSpeechInput, RecorderMockInput, recognitionConstructor, unsupportedVoiceText } from './inputs';
import { VoiceSession } from './session';
import type { VoiceState } from './session';
import { playSound, sound } from '../../shared/sound/engine';
import { SessionContext } from '../auth/session';
import { voiceSettings } from './alwaysOn';
import { parseNavCommand } from './navCommand';
import { performNav } from './navigate';

type Source = 'mock' | 'browser' | 'text';
type Feedback = { transcript: string; source: Source; message: string; applied: boolean };
/** 들은 문장을 게임에 적용한 결과. follow가 있으면 다음 렌더에서 onFollow로 넘긴다(바꾼 금액이 반영된 뒤 시작). */
export type VoiceResult<F = never> = { message: string; applied: boolean; follow?: F | null };

/** 개발 서버에서만 가짜 응답·직접 입력으로 마이크 없이 흐름을 시험할 수 있다. 운영은 항상 실제 브라우저 인식이다. */
const DEV = import.meta.env.DEV;

/**
 * 모든 게임이 같이 쓰는 음성 칸: 누르고 말하기·상시 듣기·결과 표시·개발용 가짜 응답과 직접 입력.
 * 게임은 누른 순간의 표식(capture)과 들은 문장을 적용하는 함수(apply)만 넘긴다.
 * 표식은 말하는 동안 판이나 금액이 바뀌었는지 게임이 판단하는 데 쓴다.
 */
export function GameVoice<T, F = never>({ id, title, talkLabel, mockLabel, help, ready, capture, apply, mockPhrase, onFollow }: {
  id: string; title: string; talkLabel: string; mockLabel: string; help: string; ready: boolean;
  capture: () => T; apply: (transcript: string, ticket: T) => VoiceResult<F>;
  mockPhrase?: () => string | undefined; onFollow?: (follow: F) => void;
}) {
  const [mode, setMode] = useState<'mock' | 'browser'>('browser');
  const [state, setState] = useState<VoiceState>({ phase: 'idle' });
  const [feedback, setFeedback] = useState<Feedback | null>(null);
  const [follow, setFollow] = useState<{ value: F } | null>(null);
  const [typed, setTyped] = useState('');
  const session_ = useContext(SessionContext);
  const alwaysOn = useSyncExternalStore((run) => voiceSettings.subscribe(run), () => voiceSettings.alwaysOn);
  // 이 화면의 마이크 주인은 게임 음성 칸이다. 상단 음성 버튼은 그동안 계속 듣기를 쉰다.
  useEffect(() => voiceSettings.claimGameVoice(), []);
  // 음성 칸이 화면 밖이면 오른쪽 가장자리에 작은 말하기 버튼을 띄운다(2026-11-12 화면 점검 ④: 칸이 첫 화면 아래에 있었다).
  const panel = useRef<HTMLDivElement>(null);
  const [panelSeen, setPanelSeen] = useState(true);
  const [listenOn, setListenOn] = useState(false);
  useEffect(() => {
    const el = panel.current;
    if (!el || typeof IntersectionObserver === 'undefined') return;
    const observer = new IntersectionObserver(([entry]) => setPanelSeen(entry.isIntersecting), { threshold: 0.35 });
    observer.observe(el);
    return () => observer.disconnect();
  }, []);
  // 누른 순간의 표식. 표식 자체가 null일 수 있어 상자에 담는다. 세션 콜백은 처음 렌더의 것이므로 처리 함수도 ref로 최신 것을 쓴다.
  const ticket = useRef<{ value: T } | null>(null);
  const handle = useRef<(transcript: string, source: Source) => void>(() => {});
  handle.current = (transcript, source) => {
    const sent = ticket.current;
    ticket.current = null;
    if (!sent) return;
    const result = apply(transcript, sent.value);
    // 게임 명령이 아니면 화면 이동·잔액 명령인지 본다("로비 가자", "내 잔액 얼마야"). 게임 명령과 헷갈리지 않게 엄격하게 본다.
    const nav = result.applied ? null : parseNavCommand(transcript, { strict: true });
    if (nav) {
      setFollow(null);
      setFeedback({ transcript, source, message: nav.kind === 'balance' ? '잔액을 확인하고 있어요…' : '', applied: true });
      void performNav(nav, { isAdmin: session_?.me.role === 'ADMIN', signedIn: Boolean(session_) }).then((outcome) => {
        setFeedback({ transcript, source, message: outcome.message, applied: outcome.applied });
        playSound(outcome.applied ? 'voiceOk' : 'voiceFail');
      });
      return;
    }
    setFeedback({ transcript, source, message: result.message, applied: result.applied });
    playSound(result.applied ? 'voiceOk' : 'voiceFail');
    setFollow(result.follow != null ? { value: result.follow } : null);
  };
  const [session] = useState(() => new VoiceSession((next) => {
    setState(next);
    if (next.phase === 'success' && next.result) handle.current(next.result.transcript, next.result.source);
    else if (next.phase === 'error' || next.phase === 'canceled') ticket.current = null;
  }));
  // 듣기 시작·끝 신호. 듣는 동안(권한 요청부터 처리까지)은 효과음이 마이크에 들어가지 않게 소리 장치를 붙잡는다.
  const listening = ['permission', 'recording', 'processing'].includes(state.phase);
  useEffect(() => {
    if (!listening) return;
    return sound.holdForVoice();
  }, [listening]);
  const lastPhase = useRef(state.phase);
  useEffect(() => {
    const before = lastPhase.current;
    lastPhase.current = state.phase;
    if (state.phase === 'recording' && before !== 'recording') playSound('voiceStart');
    else if (before === 'recording' && state.phase === 'processing') playSound('voiceEnd');
    else if (state.phase === 'error' && before !== 'error') playSound('voiceFail');
  }, [state.phase]);
  // 시작처럼 금액을 바꾼 뒤에 할 일은 바뀐 금액이 반영된 다음 렌더에서 보낸다.
  useEffect(() => {
    if (!follow) return;
    setFollow(null);
    onFollow?.(follow.value);
  }, [follow]);

  const supported = Boolean(recognitionConstructor());
  const busy = ['permission', 'recording', 'processing'].includes(state.phase);
  const blocked = !ready || state.phase === 'processing' || (mode === 'browser' && !supported);
  // 누르고 말하기·상시 듣기·직접 입력이 같이 쓰는 준비: 그 순간의 표식을 잡는다.
  const prepare = () => {
    ticket.current = { value: capture() };
    setFollow(null);
  };
  // 상시 듣기: 말하기 시작한 직후에 표식을 잡고(speechStart), 문장이 끝나면 그 표식으로 적용한다. 그래서 말하는 사이에
  // 판이나 상대 베팅이 바뀌면 게임이 알아채 실행하지 않는다(2026-11-11 점검 ⑧). 시작 신호가 없었으면 끝난 순간에 잡는다.
  const speechStart = () => prepare();
  const heard = (transcript: string) => { if (!ticket.current) prepare(); handle.current(transcript, 'browser'); };
  const begin = () => {
    prepare();
    const phrase = mockPhrase?.();
    void session.begin(() => mode === 'mock' ? new RecorderMockInput(phrase) : new BrowserSpeechInput());
  };

  // 떠 있는 버튼은 늘 그려 두고 숨기기만 한다. 빼면 누르는 중인 녹음이 정리 과정에서 취소된다. 누르는 동안에는 숨기지 않는다.
  const fabHidden = (panelSeen && !busy) || listenOn || (mode === 'browser' && !supported);
  return <div className="table-voice" aria-labelledby={id} ref={panel}>
    <div className="voice-fab" hidden={fabHidden}>
      <PttButton session={session} busy={busy} recording={state.phase === 'recording'} disabled={blocked} onBegin={begin}
        label={<><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="8.5" y="2.5" width="7" height="12" rx="3.5" /><path d="M5 11a7 7 0 0 0 14 0M12 18v3.5" fill="none" /></svg>{state.phase === 'recording' ? '듣는 중' : '말하기'}</>} className="voice-fab-button" ariaLabel={`누르는 동안 말하기 (${title})`} />
    </div>
    <div className="voice-heading">
      <p className="label" id={id}>{title}</p>
      {DEV && <select className="voice-mode" value={mode} disabled={busy} aria-label="음성 입력 방식"
        onChange={(event) => { session.cancel(); setMode(event.target.value as 'mock' | 'browser'); }}>
        <option value="mock">{mockLabel}</option>
        <option value="browser" disabled={!supported}>실제 브라우저 인식{!supported ? ' (미지원)' : ''}</option>
      </select>}
    </div>
    {mode === 'browser' && !supported && <p className="voice-help" role="status">{unsupportedVoiceText()}</p>}
    <PushToTalk session={session} busy={busy} recording={state.phase === 'recording'} disabled={blocked} onBegin={begin} label={talkLabel} onHeard={heard} onSpeechStart={speechStart} canListen={mode === 'browser' && supported} onListenChange={setListenOn} autoListen={alwaysOn && mode === 'browser'} />
    <p className="voice-help">{help} · 다른 화면은 “로비 가자”·“상점 열어”, 잔액은 “내 잔액 얼마야” · 음성은 브라우저의 인식 서비스(Chrome은 Google)로 보내져 글자로 바뀌어요</p>
    {busy && <p className="voice-help" role="status">{state.phase === 'recording' ? '듣고 있어요 · 놓으면 종료' : state.phase === 'processing' ? '음성 처리 중' : '마이크 시작을 기다리는 중'}</p>}
    {(state.phase === 'error' || state.phase === 'canceled') && <p className="voice-help" role="status">{state.message}</p>}

    {feedback && <div className={`voice-candidate${feedback.applied ? '' : ' rejected'}`} role="status" aria-live="polite">
      <span className="badge">{feedback.source === 'mock' ? '가짜 응답' : feedback.source === 'text' ? '직접 입력' : '실제 인식'}</span>
      <p className="transcript">“{feedback.transcript}”</p>
      <p>{feedback.message}</p>
    </div>}

    {DEV && <form className="voice-typed" onSubmit={(event) => {
      event.preventDefault();
      if (!typed.trim() || !ready) return;
      prepare();
      handle.current(typed.trim(), 'text');
      setTyped('');
    }}>
      <input value={typed} maxLength={50} placeholder="개발용: 인식 문장 직접 입력" aria-label="개발용 인식 문장 직접 입력"
        disabled={!ready} onChange={(event) => setTyped(event.target.value)} />
      <button type="submit" className="cancel" disabled={!ready || !typed.trim()}>해석</button>
    </form>}
  </div>;
}
