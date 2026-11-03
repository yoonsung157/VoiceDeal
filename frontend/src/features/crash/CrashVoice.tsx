import { useRef, useState } from 'react';
import { PushToTalk } from '../voice/PushToTalk';
import { BrowserSpeechInput, RecorderMockInput, recognitionConstructor } from '../voice/inputs';
import { VoiceSession } from '../voice/session';
import type { VoiceState } from '../voice/session';
import type { useCrash } from './useCrash';
import { parseCrashCommand } from './voiceCommand';
import type { VoiceTicket } from './voiceCommand';

type Game = ReturnType<typeof useCrash>;
const MOCK_PHRASE = '천 걸어';
type Feedback = { transcript: string; source: 'mock' | 'browser' | 'text'; message: string; applied: boolean };

/** 개발 서버에서만 가짜 응답·직접 입력으로 마이크 없이 흐름을 시험할 수 있다. 운영은 항상 실제 브라우저 인식이다. */
const DEV = import.meta.env.DEV;

/** 크래시 음성 명령. 금액을 정해 “걸어”로 걸고, 오르는 동안 “멈춰”로 멈춘다. */
export function CrashVoice({ game }: { game: Game }) {
  const [mode, setMode] = useState<'mock' | 'browser'>('browser');
  const [state, setState] = useState<VoiceState>({ phase: 'idle' });
  const [feedback, setFeedback] = useState<Feedback | null>(null);
  const [typed, setTyped] = useState('');
  const ticket = useRef<VoiceTicket | null>(null);
  const handle = useRef<(transcript: string, source: Feedback['source']) => void>(() => {});
  handle.current = (transcript, source) => {
    const sent = ticket.current;
    ticket.current = null;
    if (!sent) return;
    const command = parseCrashCommand(transcript);
    // "멈춰"는 말하는 동안 판이 그대로면 금액 버전과 관계없이 지금 배수로 멈춘다.
    const current = game.voiceTicket();
    const outcome = game.applyVoice(command, command.kind === 'cashout' && sent.roundId === current.roundId ? current : sent);
    setFeedback({ transcript, source, message: outcome.message, applied: outcome.applied });
  };
  const [session] = useState(() => new VoiceSession((next) => {
    setState(next);
    if (next.phase === 'success' && next.result) handle.current(next.result.transcript, next.result.source);
    else if (next.phase === 'error' || next.phase === 'canceled') ticket.current = null;
  }));

  const supported = Boolean(recognitionConstructor());
  const busy = ['permission', 'recording', 'processing'].includes(state.phase);
  const listening = Boolean(game.view);
  const blocked = !listening || state.phase === 'processing' || (mode === 'browser' && !supported);
  // 누르고 말하기와 상시 듣기가 같이 쓰는 준비: 그 순간의 판 번호·버전을 잡는다.
  const prepare = () => {
    ticket.current = game.voiceTicket();
  };
  const heard = (transcript: string) => { prepare(); handle.current(transcript, 'browser'); };
  const begin = () => {
    prepare();
    void session.begin(() => mode === 'mock' ? new RecorderMockInput(game.screen === 'running' ? '멈춰' : MOCK_PHRASE) : new BrowserSpeechInput());
  };

  return <div className="table-voice" aria-labelledby="crash-voice-title">
    <div className="voice-heading">
      <p className="label" id="crash-voice-title">VOICE</p>
      {DEV && <select className="voice-mode" value={mode} disabled={busy} aria-label="음성 입력 방식"
        onChange={(event) => { session.cancel(); setMode(event.target.value as 'mock' | 'browser'); }}>
        <option value="mock">가짜 응답 (“{MOCK_PHRASE}” / 오르는 중 “멈춰”)</option>
        <option value="browser" disabled={!supported}>실제 브라우저 인식{!supported ? ' (미지원)' : ''}</option>
      </select>}
    </div>
    {mode === 'browser' && !supported && <p className="voice-help" role="status">이 브라우저는 음성 인식을 지원하지 않아요. PC·안드로이드 Chrome에서 써 주세요. 버튼으로는 계속할 수 있어요.</p>}
    <PushToTalk session={session} busy={busy} recording={state.phase === 'recording'} disabled={blocked} onBegin={begin} label="누르고 말하기" onHeard={heard} canListen={mode === 'browser' && supported} />
    <p className="voice-help">예: “천 걸어”, “5천 베팅”, “취소”, 오르는 동안 “멈춰” · 말을 글자로 바꾸는 데 1~2초 걸려 그만큼 늦게 멈춰요 · 음성은 브라우저의 인식 서비스(Chrome은 Google)로 보내져요</p>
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
