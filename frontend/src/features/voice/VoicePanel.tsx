import { useEffect, useRef, useState } from 'react';
import { BrowserSpeechInput, RecorderMockInput, recognitionConstructor } from './inputs';
import { VoiceSession } from './session';
import type { VoicePhase, VoiceState } from './session';
import { PHRASES, summarize, toMarkdown, toTrial } from './trials';
import type { Trial, TrialMode } from './trials';

const labels: Record<VoicePhase, string> = {
  idle: '말할 준비가 됐어요', permission: '마이크 시작을 기다리는 중', recording: '듣고 있어요 · 놓으면 종료',
  processing: '음성 처리 중', success: '결과를 확인해 주세요', error: '다시 시도해 주세요', canceled: '취소됨',
};
export function VoicePanel() {
  const [mode, setMode] = useState<TrialMode>('mock');
  const [consent, setConsent] = useState(false);
  const [state, setState] = useState<VoiceState>({ phase: 'idle' });
  const [target, setTarget] = useState(PHRASES[0]);
  const [trials, setTrials] = useState<Trial[]>([]);
  const [copied, setCopied] = useState('');
  // The session outlives renders, so it reads the current selection through refs.
  const current = useRef({ mode, target });
  current.current = { mode, target };
  const [session] = useState(() => new VoiceSession((next) => {
    setState(next);
    const trial = toTrial(next, current.current.mode, current.current.target);
    if (trial) setTrials((list) => [...list, trial]);
  }));
  const held = useRef<number | 'keyboard' | null>(null);
  const supported = Boolean(recognitionConstructor());
  const busy = ['permission', 'recording', 'processing'].includes(state.phase);
  const blocked = state.phase === 'processing' || (mode === 'browser' && (!supported || !consent));
  const cancel = () => { held.current = null; session.cancel(); };
  useEffect(() => {
    const loseFocus = () => { held.current = null; session.cancel(); };
    const hide = () => { if (document.hidden) loseFocus(); };
    window.addEventListener('blur', loseFocus);
    window.addEventListener('pagehide', loseFocus);
    document.addEventListener('visibilitychange', hide);
    return () => {
      window.removeEventListener('blur', loseFocus);
      window.removeEventListener('pagehide', loseFocus);
      document.removeEventListener('visibilitychange', hide);
      held.current = null; session.cancel();
    };
  }, [session]);
  const begin = () => { void session.begin(() => mode === 'mock' ? new RecorderMockInput() : new BrowserSpeechInput()); };
  const release = () => { held.current = null; void session.finish(); };
  const summary = summarize(trials);
  const copy = () => {
    navigator.clipboard.writeText(toMarkdown(trials, navigator.userAgent))
      .then(() => setCopied('표를 복사했어요.'), () => setCopied('복사하지 못했어요. 브라우저 권한을 확인해 주세요.'));
  };
  return <section className="voice-panel" aria-labelledby="voice-title">
    <div className="voice-heading"><div><p className="eyebrow">VOICE LAB</p><h2 id="voice-title">한국어 음성 시험</h2></div><span className="badge">게임 실행 없음</span></div>
    <p>누르고 말한 뒤 놓아 주세요. 인식 결과는 후보로만 표시하며 칩은 변하지 않아요.</p>
    <label className="field">시험 방식
      <select value={mode} disabled={busy} onChange={(event) => { cancel(); setMode(event.target.value as 'mock' | 'browser'); }}>
        <option value="mock">녹음 + 가짜 응답 시험</option>
        <option value="browser" disabled={!supported}>실제 브라우저 인식{!supported ? ' (미지원)' : ''}</option>
      </select>
    </label>
    {mode === 'mock' ? <p className="notice">실제 마이크로 녹음하지만 음성인식은 하지 않아요. 항상 “뱅커에 500칩”이라는 가짜 결과를 표시해요. 녹음은 업로드하거나 저장하지 않아요.</p>
      : <label className="notice consent"><input type="checkbox" checked={consent} disabled={busy} onChange={(event) => setConsent(event.target.checked)} />브라우저 제공업체의 외부 서비스로 음성이 전송될 수 있음을 확인했어요. 한국어 인식 품질을 시험할게요.</label>}
    {!supported && <p className="notice">이 브라우저는 실제 인식 API를 제공하지 않아요. 녹음 시험은 별도로 사용할 수 있어요.</p>}
    <label className="field">말할 문장
      <select value={target} disabled={busy} onChange={(event) => setTarget(event.target.value)}>
        {PHRASES.map((phrase) => <option key={phrase} value={phrase}>{phrase}</option>)}
      </select>
    </label>
    <div className="voice-actions">
      <button type="button" className={`ptt ${state.phase === 'recording' ? 'recording' : ''}`} disabled={blocked}
        aria-label="누르는 동안 말하기" aria-pressed={state.phase === 'recording'}
        onPointerDown={(event) => {
          if (event.button !== 0 || held.current !== null || busy) return;
          event.preventDefault(); event.currentTarget.focus();
          event.currentTarget.setPointerCapture(event.pointerId); held.current = event.pointerId; begin();
        }}
        onPointerUp={(event) => { if (held.current === event.pointerId) release(); }}
        onPointerCancel={cancel}
        onLostPointerCapture={(event) => { if (held.current === event.pointerId) cancel(); }}
        onKeyDown={(event) => {
          if (event.key === 'Escape') { cancel(); return; }
          if (event.key !== ' ' && event.key !== 'Enter') return;
          event.preventDefault();
          if (event.repeat || held.current !== null || busy) return;
          held.current = 'keyboard'; begin();
        }}
        onKeyUp={(event) => {
          if ((event.key === ' ' || event.key === 'Enter') && held.current === 'keyboard') { event.preventDefault(); release(); }
        }}
        onBlur={() => { if (held.current !== null) cancel(); }}
        onContextMenu={(event) => event.preventDefault()}>누르고 말하기</button>
      <button type="button" className="cancel" disabled={!busy} onClick={cancel}>취소</button>
    </div>
    <p className="voice-help">마우스·터치 또는 포커스 후 Space/Enter · 최대 10초 · 권한 대기 중 놓으면 취소</p>
    <div className="voice-state" role="status" aria-live="polite"><strong>{labels[state.phase]}</strong>{state.message && <p>{state.message}</p>}</div>
    {state.result && <div className="voice-result">
      <span className="badge">{state.result.source === 'mock' ? '가짜 응답 · 인식 결과 아님' : '실제 브라우저 인식 · 미실행 후보'}</span>
      <p className="transcript">{state.result.transcript}</p>
      <p className="voice-help">놓은 뒤 결과까지 {state.latencyMs}ms{state.result.source === 'mock' ? ' (실제 STT 지연 아님)' : ''}</p>
      {state.result.bytes !== undefined && <p className="voice-help">녹음 {state.result.bytes} bytes · {state.result.mime || '기본 형식'}</p>}
    </div>}
    {trials.length > 0 && <div className="voice-trials">
      <div className="voice-heading"><h3>시험 기록</h3>
        <div className="voice-actions"><button type="button" className="cancel" onClick={copy}>표 복사</button>
          <button type="button" className="cancel" disabled={busy} onClick={() => { setTrials([]); setCopied(''); }}>초기화</button></div></div>
      <p className="voice-help">실제 인식 {summary.total}회 · 일치 {summary.matched}회 · 실패 {summary.failed}회 · 지연 중앙값 {summary.medianMs ?? '-'}ms{copied && ` · ${copied}`}</p>
      <ol>{trials.map((trial, index) => <li key={index} className={trial.match ? 'match' : undefined}>
        <span className="badge">{trial.mode === 'browser' ? '실제' : '가짜'}</span> {trial.expected} → {trial.transcript ?? `실패: ${trial.error}`}
        {trial.latencyMs !== undefined && ` · ${trial.latencyMs}ms`}</li>)}</ol>
    </div>}
  </section>;
}
