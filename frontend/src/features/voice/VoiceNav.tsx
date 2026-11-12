import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { playSound, sound } from '../../shared/sound/engine';
import { ContinuousListener } from './continuous';
import type { ListenState } from './continuous';
import { BrowserSpeechInput, recognitionConstructor } from './inputs';
import { VoiceSession } from './session';
import type { VoiceState } from './session';
import { PttButton } from './PushToTalk';
import { voiceSettings } from './alwaysOn';
import type { VoiceSettings } from './alwaysOn';
import { parseNavCommand } from './navCommand';
import { performNav } from './navigate';
import type { NavOutcome } from './navigate';
import type { NavCommand } from './navCommand';

interface Props {
  isAdmin: boolean; signedIn: boolean;
  settings?: VoiceSettings;
  /** 시험에서 바꿔 끼운다. */
  run?: (command: NavCommand) => Promise<NavOutcome>;
  supported?: boolean;
  createListener?: (heard: (transcript: string) => void, state: (s: ListenState) => void) => ContinuousListener;
}

const FEEDBACK_MS = 4000;

/**
 * 상단 바의 음성 버튼(2026-11-12 사용자 지시 "A로 가자"): 어느 화면에서나 누르고 말해 화면을 옮기거나 잔액을 묻는다.
 * 설정 "음성 계속 켜두기"가 켜져 있으면 누르지 않아도 계속 듣는다. 게임 음성 칸이 있는 화면에서는 그 칸이 마이크를
 * 쓰므로(이동 명령도 알아들음) 이 버튼은 계속 듣기를 쉰다. 계속 듣는 중 못 알아들은 말은 조용히 넘긴다(대화가 섞이므로).
 */
export function VoiceNav({ isAdmin, signedIn, settings = voiceSettings, run, supported = Boolean(recognitionConstructor()), createListener }: Props) {
  const alwaysOn = useSyncExternalStore((cb) => settings.subscribe(cb), () => settings.alwaysOn);
  const gameVoice = useSyncExternalStore((cb) => settings.subscribe(cb), () => settings.gameVoiceActive);
  const [state, setState] = useState<VoiceState>({ phase: 'idle' });
  const [listen, setListen] = useState<ListenState>({ on: false });
  const [feedback, setFeedback] = useState<{ text: string; ok: boolean } | null>(null);
  const [hidden, setHidden] = useState(() => typeof document !== 'undefined' && document.hidden);

  const latest = useRef({ isAdmin, signedIn, run });
  latest.current = { isAdmin, signedIn, run };
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const show = (text: string, ok: boolean) => {
    clearTimeout(timer.current);
    setFeedback({ text, ok });
    timer.current = setTimeout(() => setFeedback(null), FEEDBACK_MS);
  };
  useEffect(() => () => clearTimeout(timer.current), []);

  const handle = useRef<(transcript: string, pressed: boolean) => void>(() => {});
  handle.current = (transcript, pressed) => {
    const command = parseNavCommand(transcript);
    if (!command) {
      if (pressed) { show(`“${transcript}” — 어디로 갈지 못 알아들었어요. 예: “블랙잭 가자”, “로비”, “내 잔액 얼마야”`, false); playSound('voiceFail'); }
      return;
    }
    const { isAdmin: admin, signedIn: signed, run: runner } = latest.current;
    if (command.kind === 'balance') show('잔액을 확인하고 있어요…', true);
    void (runner ?? ((c: NavCommand) => performNav(c, { isAdmin: admin, signedIn: signed })))(command).then((outcome) => {
      show(outcome.message, outcome.applied);
      playSound(outcome.applied ? 'voiceOk' : 'voiceFail');
    });
  };

  const [session] = useState(() => new VoiceSession((next) => {
    setState(next);
    if (next.phase === 'success' && next.result) handle.current(next.result.transcript, true);
    else if (next.phase === 'error') show(next.message ?? '음성을 처리하지 못했어요.', false);
  }));
  const [listener] = useState(() => createListener
    ? createListener((t) => handle.current(t, false), setListen)
    : new ContinuousListener((t) => handle.current(t, false), setListen, undefined, null));

  const busy = ['permission', 'recording', 'processing'].includes(state.phase);
  useEffect(() => { if (busy) return sound.holdForVoice(); }, [busy]);

  // 계속 듣기: 설정이 켜져 있고, 게임 음성 칸이 없고, 이 탭을 보고 있을 때만.
  useEffect(() => {
    const visible = () => setHidden(document.hidden);
    document.addEventListener('visibilitychange', visible);
    return () => document.removeEventListener('visibilitychange', visible);
  }, []);
  const shouldListen = supported && alwaysOn && !gameVoice && !hidden;
  useEffect(() => {
    if (shouldListen) { session.cancel(); listener.start(); }
    else listener.stop();
  }, [shouldListen, listener, session]);
  useEffect(() => () => listener.stop(), [listener]);
  useEffect(() => {
    if (gameVoice) return;
    sound.setListening(listen.on);
    return () => sound.setListening(false);
  }, [listen.on, gameVoice]);
  // 계속 듣기가 스스로 꺼졌으면(권한 거부 등) 이유를 보여 준다.
  useEffect(() => { if (!listen.on && listen.message) show(listen.message, false); }, [listen]);

  if (!supported) return null;
  const on = listen.on;
  return <div className="voice-nav">
    <PttButton session={session} busy={busy} recording={state.phase === 'recording'} disabled={on || state.phase === 'processing'}
      onBegin={() => { void session.begin(() => new BrowserSpeechInput()); }}
      className={`voice-nav-button${on ? ' on' : ''}`}
      ariaLabel={on ? '음성 계속 듣는 중 (화면 이동·잔액)' : '누르는 동안 말하기 (화면 이동·잔액)'}
      label={<><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="8.5" y="2.5" width="7" height="12" rx="3.5" /><path d="M5 11a7 7 0 0 0 14 0M12 18v3.5" fill="none" /></svg>
        {on && <span className="voice-nav-dot" aria-hidden="true" />}</>} />
    {(feedback || state.phase === 'recording') && <p className={`voice-nav-bubble${feedback && !feedback.ok ? ' rejected' : ''}`} role="status" aria-live="polite">
      {state.phase === 'recording' ? '듣고 있어요 · 놓으면 보내요' : feedback?.text}</p>}
  </div>;
}
