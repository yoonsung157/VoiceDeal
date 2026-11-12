import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, onToppedUp } from '../../shared/api/client';
import { useSession } from '../auth/session';
import { watchChanges } from '../sevenPoker/socket';
import type { LinkStatus } from '../sevenPoker/socket';
import { cancelCrashBet, cashOut, crashSocketUrl, formatMultiplier, getCrash, isCrashChange, multiplierAt, placeCrashBet, stakeProblem } from './api';
import type { CrashView } from './api';
import { isStale } from './voiceCommand';
import type { CrashVoiceCommand, VoiceTicket } from './voiceCommand';
import { playSound } from '../../shared/sound/engine';
import { useGrowSound, useKeySound } from '../../shared/sound/useSound';

/** 단계가 끝났는데 알림이 오지 않으면 이만큼 뒤에 직접 다시 읽는다. */
const LATE_REFRESH_MS = 1500;
/** 배수가 오르는 동안 알림 없이도 이 간격으로 다시 읽는다(다른 사람이 멈춘 것을 놓쳤을 때). */
const RUNNING_REFRESH_MS = 3000;
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

/**
 * loading: 처음 읽는 중, idle: 다음 판 준비, betting: 베팅 받는 중, placed: 이번 판에 걸었음(마감 전 취소 가능),
 * waiting: 베팅 마감·출발 직전, running: 배수가 오르는 중, crashed: 터짐(또는 100배 도달), offline: 서버 연결 안 됨.
 */
export type CrashScreen = 'loading' | 'idle' | 'betting' | 'placed' | 'waiting' | 'running' | 'crashed' | 'offline';

export interface VoiceOutcome { message: string; applied: boolean }

/** 크래시 공유 판을 따라간다. 배수가 오르는 동안은 화면 프레임마다 서버 시각으로 맞춘 배수를 다시 그린다. */
export function useCrash() {
  const { signedOut } = useSession();
  const [view, setView] = useState<CrashView | null>(null);
  const [offline, setOffline] = useState(false);
  const [link, setLink] = useState<LinkStatus>('connecting');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const [now, setNow] = useState(() => Date.now());
  const [stake, setStake] = useState(1000);
  const offset = useRef(0);
  const lastRefresh = useRef(0);
  const shownRound = useRef<number | null | undefined>(undefined);
  const generation = useRef(0);
  // 다시 읽기 순번. 알림·시계·베팅 뒤 읽기가 겹치면 늦게 도착한 옛 응답이 새 상태를 덮지 않게 이미 반영한 것보다 먼저 보낸 요청의 응답은 버린다(2026-11-11 점검 ⑨).
  // 예전에는 멈추기 뒤 옛 응답이 늦게 와 "멈추기" 버튼이 다시 켜지고 배수가 계속 오르는 것처럼 보일 수 있었다.
  const seq = useRef(0);
  const applied = useRef(0);
  // 보내는 중이면 음성·스페이스 키로 같은 동작을 또 보내지 않는다(새 요청 ID로 두 번 나가던 것, 2026-11-11 점검 ⑫).
  const sending = useRef(false);
  // 판 번호와 금액이 바뀔 때마다 오른다. 말하는 동안 바뀐 상태에 늦게 온 음성 결과를 적용하지 않는다.
  const version = useRef(0);

  const refresh = useCallback(async () => {
    const gen = generation.current;
    const mine = ++seq.current;
    lastRefresh.current = Date.now();
    try {
      const next = await getCrash();
      if (gen !== generation.current || mine < applied.current) return;
      applied.current = mine;
      offset.current = Date.parse(next.serverNow) - Date.now();
      if (shownRound.current !== undefined && shownRound.current !== next.roundId) setMessage('');
      shownRound.current = next.roundId;
      setView(next);
      setOffline(false);
    } catch (error) {
      if (gen !== generation.current || mine < applied.current) return;
      if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
      setOffline(true);
      setMessage(errorText(error));
    }
  }, [signedOut]);

  useEffect(() => {
    const stop = watchChanges({
      roomId: null, url: crashSocketUrl(window.location), relevant: isCrashChange,
      onChange: () => { void refresh(); }, onStatus: setLink,
    });
    return () => { generation.current++; stop(); };
  }, [refresh]);

  useEffect(() => onToppedUp(() => { void refresh(); }), [refresh]);

  const latest = useRef(view);
  latest.current = view;
  // 시계. 배수가 오르는 동안은 매 프레임, 아니면 0.2초마다 다시 그린다. 단계 끝이 지났는데 알림이 늦으면 직접 다시 읽는다.
  useEffect(() => {
    let frame = 0;
    let timer = 0;
    const loop = () => {
      const current = Date.now();
      setNow(current);
      const v = latest.current;
      const serverNow = current + offset.current;
      const ends = v?.phaseEndsAt;
      const late = ends ? serverNow - Date.parse(ends) > LATE_REFRESH_MS : false;
      const sinceRefresh = current - lastRefresh.current;
      if ((late || !v) && sinceRefresh > LATE_REFRESH_MS) void refresh();
      else if (v?.phase === 'RUNNING' && sinceRefresh > RUNNING_REFRESH_MS) void refresh();
      if (v?.phase === 'RUNNING') frame = window.requestAnimationFrame(loop);
      else timer = window.setTimeout(loop, 200);
    };
    loop();
    return () => { window.cancelAnimationFrame(frame); window.clearTimeout(timer); };
  }, [refresh]);

  const serverNow = now + offset.current;
  const mine = view?.myBet ?? null;
  const live = mine !== null && mine.outcome === null;
  const bettingOpen = view?.phase === 'BETTING' && Boolean(view.phaseEndsAt) && Date.parse(view.phaseEndsAt!) > serverNow;
  const screen: CrashScreen = !view ? (offline ? 'offline' : 'loading')
    : view.phase === 'BETTING' ? (!bettingOpen ? 'waiting' : mine ? 'placed' : 'betting')
      : view.phase === 'RUNNING' ? 'running'
        : view.phase === 'SHOWING' ? 'crashed' : 'idle';
  // 터진 뒤에는 서버가 알려 준 터진 배수, 오르는 중에는 서버 시각으로 계산한 배수.
  const multiplier = !view ? 1
    : view.phase === 'RUNNING' && view.startedAt ? multiplierAt(serverNow - Date.parse(view.startedAt), view.growth, view.maxMultiplier)
      : (view.phase === 'SHOWING' || view.phase === 'IDLE') && view.crashPoint !== null ? view.crashPoint : 1;
  const balance = view?.balance ?? 0;
  const blocked = stakeProblem(stake, balance);

  const state = useRef({ screen, stake, view, live, multiplier });
  state.current = { screen, stake, view, live, multiplier };
  const roundRef = view?.roundId ?? null;
  useEffect(() => { version.current++; }, [roundRef]);

  /** 같은 요청을 한 번 더 보내도 서버는 한 번만 처리한다(requestId). 연결 문제면 한 번 다시 보낸다. */
  const send = async <T,>(run: () => Promise<T>, done: (value: T) => string) => {
    sending.current = true;
    setBusy(true); setMessage('');
    try {
      let value: T;
      try { value = await run(); } catch (error) {
        if (error instanceof ApiError) throw error;
        value = await run();
      }
      setMessage(done(value));
      return true;
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) { signedOut(); return false; }
      setMessage(errorText(error));
      return false;
    } finally {
      sending.current = false;
      setBusy(false);
      void refresh();
    }
  };

  const place = (amount = state.current.stake) => {
    if (sending.current) return false;
    const { view: v, screen: s } = state.current;
    if (!v || v.roundId === null || s !== 'betting') return false;
    const reason = stakeProblem(amount, v.balance);
    if (reason) { setMessage(reason); return false; }
    const requestId = crypto.randomUUID();
    const roundId = v.roundId;
    void send(() => placeCrashBet({ requestId, roundId, stake: amount }),
      () => { playSound('betPlaced'); return `${amount.toLocaleString('ko-KR')}칩을 걸었어요. 출발하면 “멈추기”를 눌러요.`; });
    return true;
  };

  const cancel = () => {
    if (sending.current) return false;
    const v = state.current.view;
    if (!v || v.roundId === null || state.current.screen !== 'placed') return false;
    const requestId = crypto.randomUUID();
    const roundId = v.roundId;
    void send(() => cancelCrashBet({ requestId, roundId }), () => { playSound('chipStack'); return '베팅을 취소하고 칩을 돌려받았어요.'; });
    return true;
  };

  const cashout = () => {
    if (sending.current) return false;
    const v = state.current.view;
    if (!v || v.roundId === null || state.current.screen !== 'running' || !state.current.live) return false;
    const requestId = crypto.randomUUID();
    const roundId = v.roundId;
    void send(() => cashOut({ requestId, roundId }),
      (r) => { playSound('cashout'); return `${formatMultiplier(r.multiplier)}에 멈춰 ${r.payout.toLocaleString('ko-KR')}칩을 받았어요.`; });
    return true;
  };

  const changeStake = (next: number) => { version.current++; setStake(Math.max(0, next)); setMessage(''); };

  const voiceTicket = (): VoiceTicket => ({ roundId: state.current.view?.roundId ?? -1, version: version.current });

  /** 음성: "멈춰"는 지금 배수로 멈추고, 금액은 고쳐 두며 "걸어"가 있으면 바로 건다. "취소"는 건 베팅을 물린다. */
  const applyVoice = (command: CrashVoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    const { screen: s, live: stillIn } = state.current;
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    if (command.kind === 'cashout') {
      if (s === 'running' && stillIn) { cashout(); return { message: '멈추기를 보냈어요.', applied: true }; }
      return { message: s === 'running' ? '멈출 베팅이 없어요.' : '지금은 멈출 수 없어요. 출발한 뒤에 말해 주세요.', applied: false };
    }
    if (command.kind === 'cancel') {
      if (s === 'placed') { cancel(); return { message: '베팅 취소를 요청했어요.', applied: true }; }
      return { message: '취소할 베팅이 없어요.', applied: false };
    }
    if (s === 'placed') return { message: '이번 판에 이미 걸었어요. 바꾸려면 “취소”라고 말한 뒤 다시 걸어 주세요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 판이나 금액이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    const nextStake = command.stake ?? state.current.stake;
    if (command.stake !== null) changeStake(nextStake);
    if (!command.start) return { message: '금액을 바꿨어요. “걸어”라고 말하거나 베팅하기를 누르면 걸려요.', applied: true };
    if (s !== 'betting') return { message: '지금은 베팅 시간이 아니에요. 다음 베팅 시간에 다시 말해 주세요.', applied: command.stake !== null };
    return place(nextStake) ? { message: '베팅을 보냈어요.', applied: true } : { message: '걸 수 없어요. 금액을 확인해 주세요.', applied: false };
  };

  // 소리: 새 판 벨·남은 5초 똑딱 → 출발 시동 → 걷기·뛰기 발소리, 5배부터 로켓(배수에 맞춰 빨라짐) → 2·5·10배 단계 → 다른 사람 멈춤 틱 → 터짐(100배는 특별).
  const roundId = view?.roundId ?? null;
  const left = bettingOpen && view?.phaseEndsAt ? Math.ceil((Date.parse(view.phaseEndsAt) - serverNow) / 1000) : null;
  useKeySound(bettingOpen ? roundId : null, 'bell');
  useKeySound(left !== null && left <= 5 ? `${roundId}-${left}` : null, 'tick', left !== null && left <= 2 ? 1 : 0);
  const running = view?.phase === 'RUNNING';
  useKeySound(running ? roundId : null, 'engine');
  const sinceStart = running && view?.startedAt ? serverNow - Date.parse(view.startedAt) : 0;
  const gait = multiplier >= 5 ? 500 : multiplier >= 2 ? 220 : 450;
  useKeySound(running && sinceStart > 0 ? `${roundId}-${Math.floor(sinceStart / gait)}-${gait}` : null, multiplier >= 5 ? 'engine' : 'step', multiplier >= 2 ? 1 : 0);
  const tier = [2, 5, 10].filter((m) => multiplier >= m).length;
  useKeySound(running && tier > 0 ? `${roundId}-tier-${tier}` : null, 'milestone', tier);
  useGrowSound(view?.players.filter((p) => !p.me && p.cashout !== null).length ?? 0, 'tick', roundId);
  useKeySound(view?.phase === 'SHOWING' ? roundId : null, view?.crashPoint !== null && view?.crashPoint !== undefined && view.crashPoint >= view.maxMultiplier ? 'jackpot' : 'explosion');
  return {
    view, screen, multiplier, serverNow, link, message, busy, balance, stake, blocked, mine, live,
    place, cancel, cashout, changeStake, voiceTicket, applyVoice,
  };
}
