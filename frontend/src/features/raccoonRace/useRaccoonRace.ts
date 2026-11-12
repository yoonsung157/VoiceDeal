import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, onToppedUp } from '../../shared/api/client';
import { useSession } from '../auth/session';
import { watchChanges } from '../sevenPoker/socket';
import type { LinkStatus } from '../sevenPoker/socket';
import { cancelRaceBet, getRace, isRaceChange, placeRaceBet, RACERS, raceSocketUrl, secondsUntil, stakeProblem, standings } from './api';
import type { Lane, RaceView } from './api';
import { isStale } from './voiceCommand';
import type { RaceVoiceCommand, VoiceTicket } from './voiceCommand';
import { playSound } from '../../shared/sound/engine';
import { useGrowSound, useKeySound } from '../../shared/sound/useSound';

/** 단계가 끝났는데 알림이 오지 않으면 이만큼 뒤에 직접 다시 읽는다. */
const LATE_REFRESH_MS = 1500;
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

/**
 * loading: 처음 읽는 중, idle: 다음 판 준비, betting: 베팅 받는 중, placed: 이번 판에 걸었음(마감 전 취소 가능),
 * waiting: 베팅 마감·출발 직전, running: 달리는 중, finished: 결과를 보여 주는 중, offline: 서버 연결 안 됨.
 */
export type RaceScreen = 'loading' | 'idle' | 'betting' | 'placed' | 'waiting' | 'running' | 'finished' | 'offline';

export interface VoiceOutcome { message: string; applied: boolean }

/** 너구리 경주 공유 판을 따라간다. 달리는 동안은 화면 프레임마다 서버 시각으로 맞춘 자리를 다시 그린다. */
export function useRaccoonRace() {
  const { signedOut } = useSession();
  const [view, setView] = useState<RaceView | null>(null);
  const [offline, setOffline] = useState(false);
  const [link, setLink] = useState<LinkStatus>('connecting');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const [now, setNow] = useState(() => Date.now());
  const [stake, setStake] = useState(1000);
  const [lane, setLane] = useState<Lane | null>(null);
  const offset = useRef(0);
  const lastRefresh = useRef(0);
  const shownRound = useRef<number | null | undefined>(undefined);
  const generation = useRef(0);
  // 다시 읽기 순번. 알림·시계·베팅 뒤 읽기가 겹치면 늦게 도착한 옛 응답이 새 상태를 덮지 않게 이미 반영한 것보다 먼저 보낸 요청의 응답은 버린다(2026-11-11 점검 ⑨).
  const seq = useRef(0);
  const applied = useRef(0);
  // 보내는 중이면 음성·스페이스 키로 같은 동작을 또 보내지 않는다(새 요청 ID로 두 번 나가던 것, 2026-11-11 점검 ⑫).
  const sending = useRef(false);
  // 판 번호·너구리·금액이 바뀔 때마다 오른다. 말하는 동안 바뀐 상태에 늦게 온 음성 결과를 적용하지 않는다.
  const version = useRef(0);

  const refresh = useCallback(async () => {
    const gen = generation.current;
    const mine = ++seq.current;
    lastRefresh.current = Date.now();
    try {
      const next = await getRace();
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
      roomId: null, url: raceSocketUrl(window.location), relevant: isRaceChange,
      onChange: () => { void refresh(); }, onStatus: setLink,
    });
    return () => { generation.current++; stop(); };
  }, [refresh]);

  useEffect(() => onToppedUp(() => { void refresh(); }), [refresh]);

  const latest = useRef(view);
  latest.current = view;
  // 시계. 달리는 동안은 매 프레임, 아니면 0.2초마다 다시 그린다. 단계 끝이 지났는데 알림이 늦으면 직접 다시 읽는다.
  useEffect(() => {
    let frame = 0;
    let timer = 0;
    const loop = () => {
      const current = Date.now();
      setNow(current);
      const v = latest.current;
      const ends = v?.phaseEndsAt;
      const late = ends ? current + offset.current - Date.parse(ends) > LATE_REFRESH_MS : false;
      if ((late || !v) && current - lastRefresh.current > LATE_REFRESH_MS) void refresh();
      if (v?.phase === 'RUNNING') frame = window.requestAnimationFrame(loop);
      else timer = window.setTimeout(loop, 200);
    };
    loop();
    return () => { window.cancelAnimationFrame(frame); window.clearTimeout(timer); };
  }, [refresh]);

  const serverNow = now + offset.current;
  const mine = view?.myBet ?? null;
  const bettingOpen = view?.phase === 'BETTING' && Boolean(view.phaseEndsAt) && Date.parse(view.phaseEndsAt!) > serverNow;
  const screen: RaceScreen = !view ? (offline ? 'offline' : 'loading')
    : view.phase === 'BETTING' ? (!bettingOpen ? 'waiting' : mine ? 'placed' : 'betting')
      : view.phase === 'RUNNING' ? 'running'
        : view.phase === 'SHOWING' ? 'finished' : 'idle';
  const elapsed = view?.startedAt ? serverNow - Date.parse(view.startedAt) : 0;
  const balance = view?.balance ?? 0;
  const blocked = lane === null ? '먼저 1등할 너구리를 골라 주세요.' : stakeProblem(stake, balance);

  const state = useRef({ screen, stake, lane, view });
  state.current = { screen, stake, lane, view };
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

  const place = (pick = state.current.lane, amount = state.current.stake) => {
    if (sending.current) return false;
    const { view: v, screen: s } = state.current;
    if (!v || v.roundId === null || s !== 'betting') return false;
    if (pick === null) { setMessage('먼저 1등할 너구리를 골라 주세요.'); return false; }
    const reason = stakeProblem(amount, v.balance);
    if (reason) { setMessage(reason); return false; }
    const requestId = crypto.randomUUID();
    const roundId = v.roundId;
    void send(() => placeRaceBet({ requestId, roundId, lane: pick, stake: amount }),
      () => { playSound('betPlaced'); return `${pick}번 ${RACERS[pick].name}에게 ${amount.toLocaleString('ko-KR')}칩을 걸었어요.`; });
    return true;
  };

  const cancel = () => {
    if (sending.current) return false;
    const v = state.current.view;
    if (!v || v.roundId === null || state.current.screen !== 'placed') return false;
    const requestId = crypto.randomUUID();
    const roundId = v.roundId;
    void send(() => cancelRaceBet({ requestId, roundId }), () => { playSound('chipStack'); return '베팅을 취소하고 칩을 돌려받았어요.'; });
    return true;
  };

  const changeStake = (next: number) => { version.current++; setStake(Math.max(0, next)); setMessage(''); };
  const pickLane = (next: Lane) => { version.current++; setLane(next); setMessage(''); };

  const voiceTicket = (): VoiceTicket => ({ roundId: state.current.view?.roundId ?? -1, version: version.current });

  /** 음성: 너구리·금액을 고쳐 두고 "걸어"가 있으면 바로 건다. "취소"는 건 베팅을 물린다. */
  const applyVoice = (command: RaceVoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    const s = state.current.screen;
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    if (command.kind === 'cancel') {
      if (s === 'placed') { cancel(); return { message: '베팅 취소를 요청했어요.', applied: true }; }
      return { message: '취소할 베팅이 없어요.', applied: false };
    }
    if (s === 'placed') return { message: '이번 판에 이미 걸었어요. 바꾸려면 “취소”라고 말한 뒤 다시 걸어 주세요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 판이나 고른 것이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    const nextLane = command.lane ?? state.current.lane;
    const nextStake = command.stake ?? state.current.stake;
    if (command.lane !== null) pickLane(command.lane);
    if (command.stake !== null) changeStake(nextStake);
    const changed = command.lane !== null || command.stake !== null;
    if (!command.start) return { message: '골라 뒀어요. “걸어”라고 말하거나 베팅하기를 누르면 걸려요.', applied: true };
    if (s !== 'betting') return { message: '지금은 베팅 시간이 아니에요. 다음 베팅 시간에 다시 말해 주세요.', applied: changed };
    if (nextLane === null) return { message: '어느 너구리인지 말해 주세요. 예: “1번 천 걸어”.', applied: changed };
    return place(nextLane, nextStake) ? { message: '베팅을 보냈어요.', applied: true } : { message: '걸 수 없어요. 금액을 확인해 주세요.', applied: false };
  };

  // 소리: 새 판 벨·남은 5초 똑딱 → 출발 호루라기 → 발소리(0.3초마다) → 선두가 바뀌면 관중 "와" → 결승 호루라기, 내 너구리가 지면 짐.
  const roundId = view?.roundId ?? null;
  const left = bettingOpen ? secondsUntil(view?.phaseEndsAt ?? null, serverNow) : null;
  useKeySound(bettingOpen ? roundId : null, 'bell');
  useKeySound(left !== null && left <= 5 ? `${roundId}-${left}` : null, 'tick', left !== null && left <= 2 ? 1 : 0);
  const racing = screen === 'running';
  useKeySound(racing ? roundId : null, 'whistle');
  const stride = racing && elapsed > 0 ? Math.floor(elapsed / 300) : null;
  useKeySound(stride !== null ? `${roundId}-${stride}` : null, 'step', (stride ?? 0) % 2);
  const leader = racing && view?.splits && elapsed > 1500 ? standings(view.splits, elapsed)[0] : null;
  useKeySound(leader !== null ? `${roundId}-${leader}` : null, 'cheer');
  useKeySound(screen === 'finished' ? roundId : null, 'whistle');
  useKeySound(screen === 'finished' && mine && mine.payout === 0 ? `${roundId}-lose` : null, 'lose');
  return {
    view, screen, elapsed, serverNow, link, message, busy, balance, stake, lane, blocked, mine,
    place, cancel, changeStake, pickLane, voiceTicket, applyVoice,
  };
}
