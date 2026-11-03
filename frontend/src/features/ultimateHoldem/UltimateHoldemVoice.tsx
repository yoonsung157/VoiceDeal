import { useRef, useState } from 'react';
import { PushToTalk } from '../voice/PushToTalk';
import { BrowserSpeechInput, RecorderMockInput, recognitionConstructor } from '../voice/inputs';
import { VoiceSession } from '../voice/session';
import type { VoiceState } from '../voice/session';
import { formatChips } from '../../shared/cards';
import type { useUltimateHoldem } from './useUltimateHoldem';
import { isStale, parseUltimateCommand } from './voiceCommand';
import type { VoiceTicket } from './voiceCommand';

type Game = ReturnType<typeof useUltimateHoldem>;
type Feedback = { transcript: string; source: 'mock' | 'browser' | 'text'; message: string; applied: boolean };

/** 가짜 응답은 지금 할 수 있는 대표 명령을 돌려줘 실제 마이크 없이도 흐름을 시험할 수 있게 한다. */
const mockTranscript = (game: Game) => game.inRound ? (game.round?.phase === 'RIVER' ? '플레이' : '체크') : '앤티 오백 걸고 시작';

/** 개발 서버에서만 가짜 응답·직접 입력으로 마이크 없이 흐름을 시험할 수 있다. 운영은 항상 실제 브라우저 인식이다. */
const DEV = import.meta.env.DEV;

/** 얼티밋 홀덤 음성 명령. 플레이·체크·폴드는 바로 하고, 금액은 바로 바꾸며, 시작은 확인 버튼을 거친다(비디오 포커와 같은 방식). */
export function UltimateHoldemVoice({ game }: { game: Game }) {
  const [mode, setMode] = useState<'mock' | 'browser'>('browser');
  const [state, setState] = useState<VoiceState>({ phase: 'idle' });
  const [feedback, setFeedback] = useState<Feedback | null>(null);
  const [offer, setOffer] = useState<VoiceTicket | null>(null);
  const [typed, setTyped] = useState('');
  // 누른 순간의 판 번호·버전·금액 선택 버전. 세션 콜백은 처음 렌더의 것이므로 처리 함수도 ref로 최신 것을 쓴다.
  const ticket = useRef<VoiceTicket | null>(null);
  const handle = useRef<(transcript: string, source: Feedback['source']) => void>(() => {});
  handle.current = (transcript, source) => {
    const sent = ticket.current;
    ticket.current = null;
    if (!sent) return;
    const outcome = game.applyVoice(parseUltimateCommand(transcript), sent);
    setFeedback({ transcript, source, message: outcome.message, applied: outcome.applied });
    setOffer(outcome.start ?? null);
  };
  const [session] = useState(() => new VoiceSession((next) => {
    setState(next);
    if (next.phase === 'success' && next.result) handle.current(next.result.transcript, next.result.source);
    else if (next.phase === 'error' || next.phase === 'canceled') ticket.current = null;
  }));

  const supported = Boolean(recognitionConstructor());
  const busy = ['permission', 'recording', 'processing'].includes(state.phase);
  const ready = !game.busy && Boolean(game.table);
  const blocked = !ready || state.phase === 'processing' || (mode === 'browser' && !supported);
  // 누르고 말하기와 상시 듣기가 같이 쓰는 준비: 그 순간의 판 번호·버전을 잡는다.
  const prepare = () => {
    ticket.current = game.voiceTicket();
    setOffer(null);
  };
  const heard = (transcript: string) => { prepare(); handle.current(transcript, 'browser'); };
  const begin = () => {
    prepare();
    const phrase = mockTranscript(game);
    void session.begin(() => mode === 'mock' ? new RecorderMockInput(phrase) : new BrowserSpeechInput());
  };
  const offerValid = offer !== null && game.canBet && !isStale(offer, game.voiceTicket());

  return <div className="table-voice" aria-labelledby="uth-voice-title">
    <div className="voice-heading">
      <p className="label" id="uth-voice-title">VOICE PLAY</p>
      {DEV && <select className="voice-mode" value={mode} disabled={busy} aria-label="음성 입력 방식"
        onChange={(event) => { session.cancel(); setMode(event.target.value as 'mock' | 'browser'); }}>
        <option value="mock">가짜 응답 (지금 상황의 대표 명령)</option>
        <option value="browser" disabled={!supported}>실제 브라우저 인식{!supported ? ' (미지원)' : ''}</option>
      </select>}
    </div>
    {mode === 'browser' && !supported && <p className="voice-help" role="status">이 브라우저는 음성 인식을 지원하지 않아요. PC·안드로이드 Chrome에서 써 주세요. 버튼으로는 계속할 수 있어요.</p>}
    <PushToTalk session={session} busy={busy} recording={state.phase === 'recording'} disabled={blocked} onBegin={begin} label="누르고 명령 말하기" onHeard={heard} canListen={mode === 'browser' && supported} />
    <p className="voice-help">예: “앤티 오백 걸고 시작”, “트립스 백”, “4배”, “3배”, “체크”, “2배”, “플레이”, “폴드” · 판 중 행동은 바로 실행되고 시작만 확인 후 진행돼요 · 음성은 브라우저의 인식 서비스(Chrome은 Google)로 보내져 글자로 바뀌어요</p>
    {busy && <p className="voice-help" role="status">{state.phase === 'recording' ? '듣고 있어요 · 놓으면 종료' : state.phase === 'processing' ? '음성 처리 중' : '마이크 시작을 기다리는 중'}</p>}
    {(state.phase === 'error' || state.phase === 'canceled') && <p className="voice-help" role="status">{state.message}</p>}

    {feedback && <div className={`voice-candidate${feedback.applied ? '' : ' rejected'}`} role="status" aria-live="polite">
      <span className="badge">{feedback.source === 'mock' ? '가짜 응답' : feedback.source === 'text' ? '직접 입력' : '실제 인식'}</span>
      <p className="transcript">“{feedback.transcript}”</p>
      <p>{offer && !offerValid ? '판이나 금액이 바뀌어 음성 시작 제안을 취소했어요.' : feedback.message}</p>
      {offerValid && <div className="voice-actions">
        <button type="button" className="primary" onClick={() => {
          setOffer(null);
          setFeedback((f) => f && { ...f, message: '확인을 받아 카드 받기를 요청했어요.' });
          game.confirmVoiceStart(offer);
        }}>앤티 {formatChips(game.ante)}칩으로 카드 받기</button>
        <button type="button" className="cancel" onClick={() => setOffer(null)}>시작 안 함</button>
      </div>}
    </div>}

    {DEV && <form className="voice-typed" onSubmit={(event) => {
      event.preventDefault();
      if (!typed.trim() || !ready) return;
      ticket.current = game.voiceTicket();
      handle.current(typed.trim(), 'text');
      setTyped('');
    }}>
      <input value={typed} maxLength={50} placeholder="개발용: 인식 문장 직접 입력" aria-label="개발용 인식 문장 직접 입력"
        disabled={!ready} onChange={(event) => setTyped(event.target.value)} />
      <button type="submit" className="cancel" disabled={!ready || !typed.trim()}>해석</button>
    </form>}
  </div>;
}
