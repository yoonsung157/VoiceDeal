import { useRef, useState } from 'react';
import { PushToTalk } from '../voice/PushToTalk';
import { BrowserSpeechInput, RecorderMockInput, recognitionConstructor } from '../voice/inputs';
import { VoiceSession } from '../voice/session';
import type { VoiceState } from '../voice/session';
import type { useBaccarat } from './useBaccarat';
import { parseBetCommand } from './voiceCommand';
import type { VoiceTicket } from './voiceCommand';

type Game = ReturnType<typeof useBaccarat>;
type Feedback = { transcript: string; source: 'mock' | 'browser' | 'text'; message: string; applied: boolean };

/** 개발 서버에서만 가짜 응답·직접 입력으로 마이크 없이 흐름을 시험할 수 있다. 운영은 항상 실제 브라우저 인식이다. */
const DEV = import.meta.env.DEV;

/** 공유 바카라 테이블의 음성 베팅. 베팅 시간에 자리·금액을 말하면 바로 걸고, “취소”는 건 베팅을 물린다. */
export function BaccaratVoice({ game }: { game: Game }) {
  const [mode, setMode] = useState<'mock' | 'browser'>('browser');
  const [state, setState] = useState<VoiceState>({ phase: 'idle' });
  const [feedback, setFeedback] = useState<Feedback | null>(null);
  const [typed, setTyped] = useState('');
  // 누른 순간의 판 번호·선택 버전. 세션 콜백은 처음 렌더의 것이므로 처리 함수도 ref로 최신 것을 쓴다.
  const ticket = useRef<VoiceTicket | null>(null);
  const handle = useRef<(transcript: string, source: Feedback['source']) => void>(() => {});
  handle.current = (transcript, source) => {
    const sent = ticket.current;
    ticket.current = null;
    if (!sent) return;
    const outcome = game.applyVoice(parseBetCommand(transcript), sent);
    setFeedback({ transcript, source, message: outcome.message, applied: outcome.applied });
  };
  const [session] = useState(() => new VoiceSession((next) => {
    setState(next);
    if (next.phase === 'success' && next.result) handle.current(next.result.transcript, next.result.source);
    else if (next.phase === 'error' || next.phase === 'canceled') ticket.current = null;
  }));

  const supported = Boolean(recognitionConstructor());
  const busy = ['permission', 'recording', 'processing'].includes(state.phase);
  const listening = Boolean(game.view) && !game.busy;
  const blocked = !listening || state.phase === 'processing' || (mode === 'browser' && !supported);
  // 누르고 말하기와 상시 듣기가 같이 쓰는 준비: 그 순간의 판 번호·버전을 잡는다.
  const prepare = () => {
    ticket.current = game.voiceTicket();
  };
  const heard = (transcript: string) => { prepare(); handle.current(transcript, 'browser'); };
  const begin = () => {
    prepare();
    void session.begin(() => mode === 'mock' ? new RecorderMockInput() : new BrowserSpeechInput());
  };

  return <div className="table-voice" aria-labelledby="table-voice-title">
    <div className="voice-heading">
      <p className="label" id="table-voice-title">VOICE BET</p>
      {DEV && <select className="voice-mode" value={mode} disabled={busy} aria-label="음성 입력 방식"
        onChange={(event) => { session.cancel(); setMode(event.target.value as 'mock' | 'browser'); }}>
        <option value="mock">가짜 응답 (“뱅커에 500”)</option>
        <option value="browser" disabled={!supported}>실제 브라우저 인식{!supported ? ' (미지원)' : ''}</option>
      </select>}
    </div>
    {mode === 'browser' && !supported && <p className="voice-help" role="status">이 브라우저는 음성 인식을 지원하지 않아요. PC·안드로이드 Chrome에서 써 주세요. 버튼으로는 계속할 수 있어요.</p>}
    <PushToTalk session={session} busy={busy} recording={state.phase === 'recording'} disabled={blocked} onBegin={begin} label="누르고 베팅 말하기" onHeard={heard} canListen={mode === 'browser' && supported} />
    <p className="voice-help">예: “뱅커에 오백”, “플레이어 천”, “취소” · 베팅 시간에 말하면 바로 걸려요 · 음성은 브라우저의 인식 서비스(Chrome은 Google)로 보내져 글자로 바뀌어요</p>
    {busy && <p className="voice-help" role="status">{state.phase === 'recording' ? '듣고 있어요 · 놓으면 종료' : state.phase === 'processing' ? '음성 처리 중' : '마이크 시작을 기다리는 중'}</p>}
    {(state.phase === 'error' || state.phase === 'canceled') && <p className="voice-help" role="status">{state.message}</p>}

    {feedback && <div className={`voice-candidate${feedback.applied ? '' : ' rejected'}`} role="status" aria-live="polite">
      <span className="badge">{feedback.source === 'mock' ? '가짜 응답' : feedback.source === 'text' ? '직접 입력' : '실제 인식'}</span>
      <p className="transcript">“{feedback.transcript}”</p>
      <p>{feedback.message}</p>
    </div>}

    {DEV && <form className="voice-typed" onSubmit={(event) => {
      event.preventDefault();
      if (!typed.trim() || !listening) return;
      ticket.current = game.voiceTicket();
      handle.current(typed.trim(), 'text');
      setTyped('');
    }}>
      <input value={typed} maxLength={50} placeholder="개발용: 인식 문장 직접 입력" aria-label="개발용 인식 문장 직접 입력"
        disabled={!listening} onChange={(event) => setTyped(event.target.value)} />
      <button type="submit" className="cancel" disabled={!listening || !typed.trim()}>해석</button>
    </form>}
  </div>;
}
