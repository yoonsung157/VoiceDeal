import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, holdChips, onToppedUp } from '../../shared/api/client';
import { onServerBack } from '../../shared/api/serverBack';
import { useSession } from '../auth/session';
import { dealRound, drawCards, getState } from './api';
import type { RoundView } from './api';
import { FLIP_MS, RESULT_DELAY_MS, addStake, flippedSlots, isNewer, sendSame, stakeBlock } from './flow';
import type { SendDeps } from './flow';
import { isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';
import { playSound } from '../../shared/sound/engine';
import { playSequence } from '../../shared/sound/useSound';
import { revealMs } from '../../shared/revealSpeed';

export type TablePhase = 'loading' | 'ready' | 'sending' | 'retrying' | 'uncertain' | 'offline';
const BUSY: TablePhase[] = ['loading', 'sending', 'retrying'];
// 화면이 아는 판·잔액이 서버와 달라졌다는 거절. 서버 상태를 다시 읽어 맞춘다.
const RESYNC = ['STALE_STATE', 'ROUND_IN_PROGRESS', 'ROUND_FINISHED', 'ROUND_NOT_FOUND', 'INSUFFICIENT_BALANCE'];

const deps: SendDeps = { wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000] };
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';
interface Table { balance: number; lastRoundNo: number }
/** 음성 명령을 적용한 결과. start가 있으면 화면에서 한 번 더 확인한 뒤 시작한다. */
export interface VoiceOutcome { message: string; applied: boolean; start?: VoiceTicket }

/**
 * 비디오 포커 한 판의 화면 상태. 진행 중인 판은 서버(GET /api/video-poker/state)가 기준이라
 * 새로고침하면 받은 5장을 이어서 보여 준다. 남길 카드 선택은 화면에만 두고 바꾸기 요청 때 보낸다.
 * 요청은 한 번에 하나만 보내고, 응답이 불확실하면 같은 요청 ID로 다시 보낸다.
 */
export function useVideoPoker() {
  const { me, signedOut } = useSession();
  const userId = me.id;
  const [table, setTable] = useState<Table | null>(null);
  const [round, setRound] = useState<RoundView | null>(null);
  const [stake, setStake] = useState(0);
  const [held, setHeld] = useState<number[]>([]);
  const [phase, setPhase] = useState<TablePhase>('loading');
  const [message, setMessage] = useState('');
  const pending = useRef<((signal: AbortSignal) => Promise<RoundView>) | null>(null);
  // 로그아웃하거나 화면을 떠난 뒤 도착한 응답이 새 상태를 덮어쓰지 않게 한다.
  const generation = useRef(0);
  const current = useRef(round);
  const stakeVersion = useRef(0);
  current.current = round;
  // 지금 뒤집는 중인 자리와 그 순서. 다 뒤집고 RESULT_DELAY_MS가 지나야 결과·잔액을 보여 준다.
  const [flipping, setFlipping] = useState<number[]>([]);
  const [revealing, setRevealing] = useState(false);
  const timer = useRef<number | null>(null);
  const flipSounds = useRef<(() => void) | null>(null);
  const releaseChips = useRef<(() => void) | null>(null);
  const releaseHold = () => { releaseChips.current?.(); releaseChips.current = null; };
  const clearTimer = () => { if (timer.current !== null) clearTimeout(timer.current); timer.current = null; flipSounds.current?.(); flipSounds.current = null; };
  useEffect(() => () => { clearTimer(); releaseHold(); }, []);

  /** 지금 보여 주는 판보다 새 상태만 반영한다. animate면 새로 받은 카드를 차례로 뒤집고 끝난 뒤 결과를 보여 준다. */
  const apply = useCallback((view: RoundView, animate = false) => {
    const previous = current.current;
    if (!isNewer(previous, view)) return;
    current.current = view;
    setRound(view);
    clearTimer();
    if (view.phase === 'DEALT' && previous?.roundId !== view.roundId) setHeld([]);
    const settled = { balance: view.balanceAfter, lastRoundNo: view.roundNo };
    const slots = animate ? flippedSlots(previous, view) : [];
    setFlipping(slots);
    if (!slots.length) { setRevealing(false); setTable(settled); releaseHold(); return; }
    // 뒤집는 동안에는 지급 전 잔액을 보여 주어 결과가 미리 드러나지 않게 한다.
    setTable({ ...settled, balance: view.balanceAfter - (view.payout ?? 0) });
    setRevealing(true);
    const flipMs = revealMs(FLIP_MS);
    flipSounds.current = playSequence('cardFlip', flipMs ? slots.length : 1, flipMs);
    timer.current = window.setTimeout(() => {
      timer.current = null; setRevealing(false); setFlipping([]); setTable(settled); releaseHold();
      if (view.phase === 'SETTLED') { if (view.multiplier >= 25) playSound('special'); else if (!view.payout) playSound('lose'); }
    }, slots.length * flipMs + revealMs(RESULT_DELAY_MS));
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
    setPhase('loading'); setRound(null); setHeld([]); setMessage(''); pending.current = null;
    try {
      await refresh();
      if (gen !== generation.current) return;
      const resumed = current.current as RoundView | null;
      if (resumed?.phase === 'DEALT') setMessage('받아 둔 카드를 이어서 보여 드려요. 남길 카드를 고른 뒤 바꿔 주세요.');
      if (resumed) { stakeVersion.current++; setStake((s) => s || resumed.stake); }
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
  const inRound = round?.phase === 'DEALT';
  const canBet = !busy && !inRound && Boolean(table);
  const canHold = !busy && inRound;
  const blocked = table ? stakeBlock(stake, table.balance) : '서버 상태를 불러오는 중이에요.';

  const deal = () => {
    if (!table || !canBet || blocked) return;
    const request = { requestId: crypto.randomUUID(), stake, expectedRoundNo: table.lastRoundNo };
    playSound('betPlaced');
    void send((signal) => dealRound(request, signal));
  };

  const draw = (keep: number[] = held) => {
    if (!round || !canHold) return;
    const { roundId } = round;
    const request = { requestId: crypto.randomUUID(), held: [...keep].sort((a, b) => a - b), expectedVersion: round.version };
    void send((signal) => drawCards(roundId, request, signal));
  };

  const toggle = (slot: number) => {
    if (!canHold) return;
    playSound(held.includes(slot) ? 'deselect' : 'select');
    setHeld((h) => h.includes(slot) ? h.filter((i) => i !== slot) : [...h, slot].sort((a, b) => a - b));
  };

  const retry = () => { if (pending.current && phase === 'uncertain') void send(pending.current); };

  const changeStake = (next: (s: number) => number) => { stakeVersion.current++; setStake(next); };
  const voiceTicket = (): VoiceTicket => ({
    roundNo: table?.lastRoundNo ?? -1, version: round?.version ?? -1, stakeVersion: stakeVersion.current,
  });

  /** 카드 고르기·바꾸기는 바로 하고, 금액은 바로 바꾸며, 새 판 시작은 확인 표식만 돌려준다. */
  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    if (busy || !table) return { message: '지금은 처리 중이라 음성 결과를 적용하지 않았어요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 판이나 금액이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    if (command.kind === 'hold') {
      if (!inRound) return { message: '카드를 받은 뒤에 남길 카드를 고를 수 있어요.', applied: false };
      const keep = command.held ?? held;
      setHeld(keep);
      const names = keep.length ? keep.map((i) => `${i + 1}번`).join(' ') : '없음';
      if (!command.draw) return { message: `남길 카드: ${names}. “바꿔”라고 하거나 버튼을 누르면 바꿔요.`, applied: true };
      draw(keep);
      return { message: `남길 카드 ${names}(으)로 바꾸기를 요청했어요.`, applied: true };
    }
    if (inRound) return { message: '이번 판을 바꾼 뒤에 금액을 바꾸거나 새로 시작할 수 있어요.', applied: false };
    if (command.kind === 'clear') { changeStake(() => 0); return { message: '베팅 금액을 비웠어요.', applied: true }; }
    const next = command.stake ?? stake;
    if (command.stake !== null) changeStake(() => next);
    if (!command.start) return { message: '베팅 금액을 바꿨어요. 칩은 카드를 받을 때 빠져요.', applied: true };
    const reason = stakeBlock(next, table.balance);
    if (reason) return { message: `시작할 수 없어요. ${reason}`, applied: command.stake !== null };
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
    table, round, stake, held, phase, message, busy, inRound, canBet, canHold, blocked, flipping, revealing,
    add: (amount: number) => canBet && table && changeStake((s) => addStake(s, amount, table.balance)),
    reset: () => canBet && changeStake(() => 0),
    deal, draw: () => draw(), toggle, retry, voiceTicket, applyVoice, confirmVoiceStart,
    reload: () => { void load(); },
  };
}
