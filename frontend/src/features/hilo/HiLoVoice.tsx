import { useRef, useState } from 'react';
import { PushToTalk } from '../voice/PushToTalk';
import { BrowserSpeechInput, RecorderMockInput, recognitionConstructor } from '../voice/inputs';
import { VoiceSession } from '../voice/session';
import type { VoiceState } from '../voice/session';
import type { RoomView } from './api';
import { myPlayer } from './flow';
import type { useHiLoRoom } from './useHiLo';
import { decideVoice, parseVoiceCommand, voiceTicket } from './voiceCommand';
import type { VoiceTicket } from './voiceCommand';

type Game = ReturnType<typeof useHiLoRoom>;
type Feedback = { transcript: string; source: 'mock' | 'browser' | 'text'; message: string; applied: boolean };

/** 가짜 응답은 지금 할 수 있는 대표 명령을 돌려줘 실제 마이크 없이도 흐름을 시험할 수 있게 한다. */
function mockTranscript(room: RoomView | null): string {
  const hand = room?.hand;
  if (hand?.phase === 'CHOICE') return '첫 번째 버리고 세 번째 공개';
  if (hand?.phase === 'DECLARE') return '하이';
  if (hand?.myActions.CALL !== undefined) return '콜';
  if (hand?.myActions.CHECK !== undefined) return '체크';
  return '다이';
}

/** 개발 서버에서만 가짜 응답·직접 입력으로 마이크 없이 흐름을 시험할 수 있다. 운영은 항상 실제 브라우저 인식이다. */
const DEV = import.meta.env.DEV;

/** 하이로우 방의 음성 명령. 행동·초이스·선언 모두 버튼과 같은 요청을 바로 보낸다(세븐 포커 음성과 같은 방식). */
export function HiLoVoice({ game }: { game: Game }) {
  const [mode, setMode] = useState<'mock' | 'browser'>('browser');
  const [state, setState] = useState<VoiceState>({ phase: 'idle' });
  const [feedback, setFeedback] = useState<Feedback | null>(null);
  const [typed, setTyped] = useState('');
  // 누른 순간의 판 번호·버전. 세션 콜백은 처음 렌더의 것이므로 처리 함수도 ref로 최신 것을 쓴다.
  const ticket = useRef<VoiceTicket | null | undefined>(undefined);
  const handle = useRef<(transcript: string, source: Feedback['source']) => void>(() => {});
  handle.current = (transcript, source) => {
    const sent = ticket.current;
    ticket.current = undefined;
    if (sent === undefined) return;
    const decision = game.busy
      ? { kind: 'reject' as const, message: '지금은 처리 중이라 음성 결과를 적용하지 않았어요.' }
      : decideVoice(parseVoiceCommand(transcript), sent, game.room);
    if (decision.kind === 'play') game.play(decision.action);
    else if (decision.kind === 'pick') game.pick(decision.discard, decision.open);
    else if (decision.kind === 'declare') game.declare(decision.declaration);
    setFeedback({ transcript, source, message: decision.message, applied: decision.kind !== 'reject' });
  };
  const [session] = useState(() => new VoiceSession((next) => {
    setState(next);
    if (next.phase === 'success' && next.result) handle.current(next.result.transcript, next.result.source);
    else if (next.phase === 'error' || next.phase === 'canceled') ticket.current = undefined;
  }));

  const me = game.room ? myPlayer(game.room) : null;
  const running = Boolean(game.room?.hand && game.room.hand.phase !== 'SETTLED');
  const supported = Boolean(recognitionConstructor());
  const busy = ['permission', 'recording', 'processing'].includes(state.phase);
  const ready = !game.busy && running && Boolean(me && !me.folded);
  const blocked = !ready || state.phase === 'processing' || (mode === 'browser' && !supported);
  // 누르고 말하기와 상시 듣기가 같이 쓰는 준비: 그 순간의 판 번호·버전을 잡는다.
  const prepare = () => {
    ticket.current = voiceTicket(game.room);
  };
  const heard = (transcript: string) => { prepare(); handle.current(transcript, 'browser'); };
  const begin = () => {
    prepare();
    const phrase = mockTranscript(game.room);
    void session.begin(() => mode === 'mock' ? new RecorderMockInput(phrase) : new BrowserSpeechInput());
  };

  return <div className="table-voice" aria-labelledby="sp-voice-title">
    <div className="voice-heading">
      <p className="label" id="sp-voice-title">VOICE PLAY</p>
      {DEV && <select className="voice-mode" value={mode} disabled={busy} aria-label="음성 입력 방식"
        onChange={(event) => { session.cancel(); setMode(event.target.value as 'mock' | 'browser'); }}>
        <option value="mock">가짜 응답 (지금 상황의 대표 명령)</option>
        <option value="browser" disabled={!supported}>실제 브라우저 인식{!supported ? ' (미지원)' : ''}</option>
      </select>}
    </div>
    {mode === 'browser' && !supported && <p className="voice-help" role="status">이 브라우저는 음성 인식을 지원하지 않아요. PC·안드로이드 Chrome에서 써 주세요. 버튼으로는 계속할 수 있어요.</p>}
    <PushToTalk session={session} busy={busy} recording={state.phase === 'recording'} disabled={blocked} onBegin={begin} label="누르고 명령 말하기" onHeard={heard} canListen={mode === 'browser' && supported} />
    <p className="voice-help">예: “콜”, “하프”, “다이”, “첫 번째 버리고 세 번째 공개”, 선언 때 “하이”·“로우”·“스윙” · 말하면 바로 보내요 · 음성은 브라우저의 인식 서비스(Chrome은 Google)로 보내져 글자로 바뀌어요</p>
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
      ticket.current = voiceTicket(game.room);
      handle.current(typed.trim(), 'text');
      setTyped('');
    }}>
      <input value={typed} maxLength={50} placeholder="개발용: 인식 문장 직접 입력" aria-label="개발용 인식 문장 직접 입력"
        disabled={!ready} onChange={(event) => setTyped(event.target.value)} />
      <button type="submit" className="cancel" disabled={!ready || !typed.trim()}>해석</button>
    </form>}
  </div>;
}
