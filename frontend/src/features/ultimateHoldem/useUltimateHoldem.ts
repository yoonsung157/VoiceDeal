import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, holdChips, onToppedUp } from '../../shared/api/client';
import { onServerBack } from '../../shared/api/serverBack';
import { sendSame } from '../../shared/api/retry';
import type { SendDeps } from '../../shared/api/retry';
import { useSession } from '../auth/session';
import { act, dealRound, getState } from './api';
import type { RoundView } from './api';
import { ACTION_MULTIPLE, STAKE_UNIT, addTo, dealBlock, isNewer, newlyShown } from './rules';
import type { Action } from './rules';
import { isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';
import { playSound } from '../../shared/sound/engine';
import { playSequence } from '../../shared/sound/useSound';
import type { SoundName } from '../../shared/sound/recipes';
import { revealMs } from '../../shared/revealSpeed';

const ACTION_SOUND: Record<Action, [SoundName, number]> = {
  PLAY_4X: ['chipStack', 3], PLAY_3X: ['chipStack', 2], PLAY_2X: ['chipStack', 1], PLAY_1X: ['chipStack', 0], CHECK: ['knock', 0], FOLD: ['fold', 0],
};

export type TablePhase = 'loading' | 'ready' | 'sending' | 'retrying' | 'uncertain' | 'offline';
const BUSY: TablePhase[] = ['loading', 'sending', 'retrying'];
// 화면이 아는 판·잔액이 서버와 달라졌다는 거절. 서버 상태를 다시 읽어 맞춘다.
const RESYNC = ['STALE_STATE', 'ROUND_IN_PROGRESS', 'ROUND_FINISHED', 'ROUND_NOT_FOUND', 'INSUFFICIENT_BALANCE', 'INVALID_ACTION'];
/** 카드 한 장을 뒤집는 간격(ms). */
export const FLIP_MS = 450;
/** 딜러 카드까지 뒤집은 뒤 결과·잔액을 보여 주기까지 기다리는 시간(블랙잭 결과 지연과 같다). */
export const RESULT_DELAY_MS = 1200;

const deps: SendDeps = { wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000] };
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';
interface Table { balance: number; lastRoundNo: number }
export type ChipSpot = 'ANTE' | 'TRIPS';
/** 음성 명령을 적용한 결과. start가 있으면 화면에서 한 번 더 확인한 뒤 시작한다. */
export interface VoiceOutcome { message: string; applied: boolean; start?: VoiceTicket }

/**
 * 얼티밋 홀덤 한 판의 화면 상태. 진행 중인 판은 서버(GET /api/ultimate-holdem/state)가 기준이라 새로고침하면 이어서 보여 준다.
 * 금액은 바카라처럼 자리(앤티·트립스)를 고르고 칩을 던져 정하며, 블라인드는 앤티와 같은 금액이 함께 걸린다.
 * 요청은 한 번에 하나만 보내고, 응답이 불확실하면 같은 요청 ID로 다시 보낸다.
 */
export function useUltimateHoldem() {
  const { me, signedOut } = useSession();
  const userId = me.id;
  const [table, setTable] = useState<Table | null>(null);
  const [round, setRound] = useState<RoundView | null>(null);
  const [ante, setAnte] = useState(0);
  const [trips, setTrips] = useState(0);
  const [target, setTarget] = useState<ChipSpot>('ANTE');
  const [phase, setPhase] = useState<TablePhase>('loading');
  const [message, setMessage] = useState('');
  const pending = useRef<((signal: AbortSignal) => Promise<RoundView>) | null>(null);
  const generation = useRef(0);
  const current = useRef(round);
  const stakeVersion = useRef(0);
  const added = useRef<[ChipSpot, number][]>([]);
  current.current = round;
  // 지금 뒤집는 중인 카드 키와 그 순서. 다 뒤집고 결과를 보여 주기 전까지 revealing이다.
  const [flipping, setFlipping] = useState<string[]>([]);
  const [revealing, setRevealing] = useState(false);
  const timer = useRef<number | null>(null);
  const flipSounds = useRef<(() => void) | null>(null);
  const releaseChips = useRef<(() => void) | null>(null);
  const releaseHold = () => { releaseChips.current?.(); releaseChips.current = null; };
  const clearTimer = () => { if (timer.current !== null) clearTimeout(timer.current); timer.current = null; flipSounds.current?.(); flipSounds.current = null; };
  useEffect(() => () => { clearTimer(); releaseHold(); }, []);

  /** 지금 보여 주는 판보다 새 상태만 반영한다. animate면 새로 연 카드를 차례로 뒤집고, 정산이면 잠시 뒤 결과를 보여 준다. */
  const apply = useCallback((view: RoundView, animate = false) => {
    const previous = current.current;
    if (!isNewer(previous, view)) return;
    current.current = view;
    setRound(view);
    clearTimer();
    const settled = { balance: view.balanceAfter, lastRoundNo: view.roundNo };
    const keys = animate ? newlyShown(previous, view) : [];
    setFlipping(keys);
    const flipMs = revealMs(FLIP_MS);
    const wait = keys.length * flipMs + (view.phase === 'SETTLED' ? revealMs(RESULT_DELAY_MS) : 0);
    if (!animate || wait === 0) { setRevealing(false); setTable(settled); releaseHold(); return; }
    // 뒤집는 동안에는 지급 전 잔액을 보여 주어 결과가 미리 드러나지 않게 한다.
    setTable({ ...settled, balance: view.balanceAfter - (view.totalPayout ?? 0) });
    setRevealing(true);
    flipSounds.current = playSequence('cardFlip', flipMs ? keys.length : 1, flipMs);
    timer.current = window.setTimeout(() => {
      timer.current = null; setRevealing(false); setFlipping([]); setTable(settled); releaseHold();
      if (view.phase === 'SETTLED' && !view.totalPayout) playSound('lose');
    }, wait);
  }, []);

  const refresh = useCallback(async () => {
    const gen = generation.current;
    const state = await getState();
    if (gen !== generation.current) return;
    setTable({ balance: state.balance, lastRoundNo: state.lastRoundNo });
    if (state.round) apply(state.round);
  }, [apply]);

  const load = useCallback(async () => {
    const gen = ++generation.current;
    current.current = null;
    clearTimer(); releaseHold(); setRevealing(false); setFlipping([]);
    setPhase('loading'); setRound(null); setMessage(''); pending.current = null;
    try {
      await refresh();
      if (gen !== generation.current) return;
      const resumed = current.current as RoundView | null;
      if (resumed && resumed.phase !== 'SETTLED') setMessage('진행 중이던 판을 이어서 보여 드려요.');
      if (resumed) { stakeVersion.current++; setAnte((a) => a || resumed.ante); setTrips((t) => t || resumed.trips); }
      setPhase('ready');
    } catch (error) {
      if (gen !== generation.current) return;
      if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
      setPhase('offline'); setMessage(errorText(error));
    }
  }, [refresh, signedOut]);

  useEffect(() => {
    void load();
    return () => { generation.current++; };
  }, [load, userId]);
  // 처음 불러오다 서버에 연결하지 못했으면(배포·재시작 중) 서버가 돌아올 때 다시 불러온다.
  useEffect(() => phase === 'offline' ? onServerBack(() => { void load(); }) : undefined, [phase, load]);

  /** run은 요청 ID와 본문이 고정된 요청이다. 다시 확인할 때도 같은 run을 보낸다. */
  const send = async (run: (signal: AbortSignal) => Promise<RoundView>) => {
    const gen = generation.current;
    pending.current = run;
    releaseHold();
    releaseChips.current = holdChips();
    setPhase('sending'); setMessage('');
    try {
      const view = await sendSame(deps, run, () => { if (gen === generation.current) setPhase('retrying'); });
      if (gen !== generation.current) return;
      pending.current = null;
      apply(view, true);
      if (current.current !== view) releaseHold();
      setPhase('ready');
    } catch (error) {
      releaseHold();
      if (gen !== generation.current) return;
      if (error instanceof ApiError) {
        pending.current = null;
        if (error.status === 401) { signedOut(); return; }
        setMessage(error.message);
        setPhase('ready');
        if (RESYNC.includes(error.code)) void refresh().catch(() => {});
      } else {
        setPhase('uncertain');
        setMessage('결과를 아직 확인하지 못했어요. 같은 요청으로 다시 확인하면 두 번 처리되지 않아요.');
      }
    }
  };

  const busy = BUSY.includes(phase) || phase === 'uncertain' || phase === 'offline' || revealing;
  const inRound = Boolean(round && round.phase !== 'SETTLED');
  const canBet = !busy && !inRound && Boolean(table);
  const canAct = !busy && inRound;
  const blocked = table ? dealBlock(ante, trips, table.balance) : '서버 상태를 불러오는 중이에요.';

  const deal = () => {
    if (!table || !canBet || blocked) return;
    const request = { requestId: crypto.randomUUID(), ante, trips, expectedRoundNo: table.lastRoundNo };
    playSound('betPlaced');
    void send((signal) => dealRound(request, signal));
  };

  const play = (action: Action) => {
    if (!round || !canAct || !round.allowedActions.includes(action)) return;
    const { roundId } = round;
    const request = { requestId: crypto.randomUUID(), action, expectedVersion: round.version };
    playSound(...ACTION_SOUND[action]);
    void send((signal) => act(roundId, request, signal));
  };

  const retry = () => { if (pending.current && phase === 'uncertain') void send(pending.current); };

  const changeStakes = (nextAnte: number, nextTrips: number, keepAdded = false) => {
    if (!keepAdded) added.current = [];
    stakeVersion.current++; setAnte(nextAnte); setTrips(nextTrips);
  };
  /** 고른 자리에 칩 하나를 더한다. 한도를 넘으면 false(칩이 날아가지 않는다). */
  const add = (amount: number) => {
    if (!canBet) return false;
    // 최대는 없고 리버 1배 플레이까지 낼 수 있는 만큼(앤티 × 3 + 트립스 ≤ 잔액)만 올린다.
    const balance = table?.balance ?? 0;
    const floor = (n: number) => Math.max(0, Math.floor(n / STAKE_UNIT) * STAKE_UNIT);
    const [now, max] = target === 'ANTE' ? [ante, floor((balance - trips) / 3)] : [trips, floor(balance - ante * 3)];
    const next = addTo(now, amount, max);
    if (next <= now) { setMessage('잔액 안에서만 걸 수 있어요(앤티의 3배와 트립스가 필요해요).'); return false; }
    added.current.push([target, next - now]);
    setMessage('');
    if (target === 'ANTE') changeStakes(next, trips, true); else changeStakes(ante, next, true);
    return true;
  };
  const undo = () => {
    if (!canBet) return;
    const last = added.current.pop();
    if (!last) return;
    const [spot, amount] = last;
    if (spot === 'ANTE') changeStakes(Math.max(0, ante - amount), trips, true); else changeStakes(ante, Math.max(0, trips - amount), true);
  };
  const reset = () => { if (canBet) changeStakes(0, 0); };

  const voiceTicket = (): VoiceTicket => ({
    roundNo: table?.lastRoundNo ?? -1, version: round?.version ?? -1, stakeVersion: stakeVersion.current,
  });

  /** 판 중 행동은 바로 보내고, 금액은 바로 바꾸며, 새 판 시작은 확인 표식만 돌려준다. */
  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    if (busy || !table) return { message: '지금은 처리 중이라 음성 결과를 적용하지 않았어요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 판이나 금액이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    if (command.kind === 'act') {
      if (!round || !inRound) return { message: '카드를 받은 뒤에 플레이·체크·폴드를 할 수 있어요.', applied: false };
      // "플레이"만 말하면 지금 할 수 있는 가장 작은 배수로 본다(리버 1배, 플롭 2배, 프리플롭 3배).
      const action = command.action === 'PLAY'
        ? [...round.allowedActions].filter((a) => ACTION_MULTIPLE[a] > 0).sort((a, b) => ACTION_MULTIPLE[a] - ACTION_MULTIPLE[b])[0]
        : command.action;
      if (!action || !round.allowedActions.includes(action)) return { message: '지금 단계에서는 그 행동을 할 수 없어요.', applied: false };
      play(action);
      return { message: '요청했어요.', applied: true };
    }
    if (inRound) return { message: '이번 판을 끝낸 뒤에 금액을 바꾸거나 새로 시작할 수 있어요.', applied: false };
    if (command.kind === 'clear') { changeStakes(0, 0); return { message: '베팅 금액을 비웠어요.', applied: true }; }
    let nextAnte = ante;
    let nextTrips = trips;
    if (command.kind === 'bet') {
      if (command.spot === 'ANTE') nextAnte = command.stake; else nextTrips = command.stake;
      changeStakes(nextAnte, nextTrips);
      setTarget(command.spot);
      if (!command.start) return { message: '베팅 금액을 바꿨어요. 칩은 카드를 받을 때 빠져요.', applied: true };
    }
    const reason = dealBlock(nextAnte, nextTrips, table.balance);
    if (reason) return { message: `시작할 수 없어요. ${reason}`, applied: command.kind === 'bet' };
    return { message: '카드 받기를 요청했어요.', applied: true, start: voiceTicket() };
  };

  /** 음성으로 요청한 시작. 보내기 전에 금액이나 판이 바뀌었으면 시작하지 않는다. */
  const confirmVoiceStart = (ticket: VoiceTicket) => {
    if (isStale(ticket, voiceTicket())) { setMessage('금액이나 판이 바뀌어 음성 시작을 취소했어요. 다시 말해 주세요.'); return; }
    deal();
  };

  // 상단 잔액의 충전 버튼으로 충전하면 이 화면의 잔액도 맞춘다.
  useEffect(() => onToppedUp((balance) => setTable((t) => t && { ...t, balance })), []);

  return {
    table, round, ante, trips, target, phase, message, busy, inRound, canBet, canAct, blocked, flipping, revealing,
    pick: (spot: ChipSpot) => { if (canBet) setTarget(spot); }, add, undo, reset,
    deal, play, retry, voiceTicket, applyVoice, confirmVoiceStart, reload: () => { void load(); },
  };
}
