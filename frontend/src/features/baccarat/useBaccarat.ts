import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, chargedText, holdChips, topUp } from '../../shared/api/client';
import { browserStorage } from '../../shared/storage';
import { useSession } from '../auth/session';
import { getState, lookupRound, startRound } from './api';
import type { RoundResult, Side, TableState } from './api';
import { EMPTY_BET, addStake, blockReason, clearStake, removeStake, selectTarget } from './betting';
import { revealOrder } from './cards';
import { chipStack } from './chips';
import { applyCommand, isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';
import { playRound, recoverPending } from './roundFlow';
import type { FlowDeps, PendingRound } from './roundFlow';

export type TablePhase = 'loading' | 'idle' | 'starting' | 'retrying' | 'uncertain' | 'revealing' | 'done' | 'offline';
const BUSY: TablePhase[] = ['loading', 'starting', 'retrying', 'revealing'];
const REVEAL_MS = 1300;
/** 판이 끝난 뒤 화면 가운데에 결과를 띄워 두는 시간. 결과 기록판은 이 시간이 지난 뒤에 바뀐다. */
export const RESULT_SHOW_MS = 2500;
/** 결과 기록판에 남기는 최근 판 수(이번 접속 동안만). */
const HISTORY_LIMIT = 72;

const deps: FlowDeps = {
  start: startRound, lookup: lookupRound, storage: browserStorage,
  wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000],
};
/** 음성 명령을 적용한 결과. start가 있으면 화면에서 한 번 더 확인한 뒤 시작한다. */
export interface VoiceOutcome { message: string; applied: boolean; start?: VoiceTicket }
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

export function useBaccarat() {
  // 로그인한 화면에서만 쓴다. id는 새로고침 전 미확정 요청을 사용자별로 보관하는 열쇠다.
  const { me, signedOut } = useSession();
  const userId = me.id;
  const [table, setTable] = useState<TableState | null>(null);
  const [bet, setBet] = useState(EMPTY_BET);
  const [phase, setPhase] = useState<TablePhase>('loading');
  const [result, setResult] = useState<RoundResult | null>(null);
  const [revealed, setRevealed] = useState(0);
  const [message, setMessage] = useState('');
  const [history, setHistory] = useState<Side[]>([]);
  const pending = useRef<PendingRound | null>(null);
  const timers = useRef<number[]>([]);
  // 로그아웃하거나 화면을 떠난 뒤 도착한 응답이 새 상태를 덮어쓰지 않게 한다.
  const generation = useRef(0);
  // 베팅 선택이 바뀔 때마다 올린다. 말하는 동안 마우스로 바꾼 선택을 늦게 온 음성 결과가 덮어쓰지 않게 한다.
  const betVersion = useRef(0);
  // 음성 결과는 이전 렌더에서 만든 콜백으로 도착하므로 최신 상태를 ref로 읽는다.
  const latest = useRef({ table, phase, bet });
  latest.current = { table, phase, bet };

  // 카드 공개가 끝날 때까지 상단 잔액 갱신을 미루는 잠금. 공개가 끝나거나 판이 실패하면 푼다.
  const releaseChips = useRef<(() => void) | null>(null);
  const releaseHold = () => { releaseChips.current?.(); releaseChips.current = null; };
  const clearTimers = () => { timers.current.forEach(clearTimeout); timers.current = []; };
  // 가운데 결과를 보여 주는 동안 결과 기록판에 아직 올리지 않은 승자. 다음 판이 시작되면 바로 올린다.
  const unrecorded = useRef<Side | null>(null);
  const flushRecord = useCallback(() => {
    const winner = unrecorded.current;
    if (!winner) return;
    unrecorded.current = null;
    setHistory((list) => [...list, winner].slice(-HISTORY_LIMIT));
  }, []);
  useEffect(() => () => { clearTimers(); releaseHold(); }, []);

  const refresh = useCallback(async () => {
    const gen = generation.current;
    const state = await getState();
    if (gen === generation.current) setTable(state);
    return state;
  }, []);

  const show = useCallback((round: RoundResult, animate: boolean) => {
    clearTimers();
    flushRecord();
    setResult(round);
    // 결과 기록판은 카드 공개와 가운데 결과 표시가 끝난 뒤에 바꿔 결과를 미리 알려 주지 않는다.
    unrecorded.current = round.winner;
    const settled = { balance: round.balanceAfter, lastRoundNo: round.roundNo };
    if (latest.current.bet.stake > round.balanceAfter) { betVersion.current++; setBet(clearStake); }
    const steps = revealOrder(round).length;
    if (!animate) { setTable(settled); setRevealed(steps); setPhase('done'); flushRecord(); releaseHold(); return; }
    // 공개 중에는 베팅만 빠진 잔액(지급 전)을 보여 주고, 마지막 카드가 공개될 때 지급을 반영한다.
    setTable({ ...settled, balance: round.balanceAfter - round.payout });
    setRevealed(0);
    setPhase('revealing');
    for (let i = 1; i <= steps; i++) {
      timers.current.push(window.setTimeout(() => {
        setRevealed(i);
        if (i === steps) { setPhase('done'); setTable(settled); releaseHold(); }
      }, i * REVEAL_MS));
    }
    timers.current.push(window.setTimeout(flushRecord, steps * REVEAL_MS + RESULT_SHOW_MS));
  }, [flushRecord]);

  const load = useCallback(async (id: number) => {
    const gen = ++generation.current;
    setPhase('loading'); setResult(null); setHistory([]); setMessage(''); pending.current = null; unrecorded.current = null;
    clearTimers(); releaseHold();
    try {
      const recovered = await recoverPending(deps, id);
      if (gen !== generation.current) return;
      await refresh();
      if (recovered.result) {
        show(recovered.result, false);
        setMessage('새로고침 전에 진행한 게임 결과예요.');
      } else {
        if (recovered.pending) setMessage('이전 게임 요청은 처리되지 않았어요. 칩은 그대로예요.');
        setPhase('idle');
      }
    } catch (error) {
      if (gen !== generation.current) return;
      if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
      setPhase('offline'); setMessage(errorText(error));
    }
  }, [refresh, show, signedOut]);

  useEffect(() => {
    void load(userId);
    return () => { generation.current++; };
  }, [load, userId]);

  const run = async (round: PendingRound) => {
    flushRecord();
    releaseHold();
    releaseChips.current = holdChips();
    let revealing = false;
    const gen = generation.current;
    pending.current = round;
    setPhase('starting'); setMessage('');
    try {
      const done = await playRound(deps, round, () => { if (gen === generation.current) setPhase('retrying'); });
      if (gen !== generation.current) return;
      pending.current = null;
      revealing = true;
      show(done, true);
    } catch (error) {
      if (gen !== generation.current) return;
      if (error instanceof ApiError) {
        pending.current = null;
        if (error.status === 401) { signedOut(); return; }
        setMessage(error.message);
        setPhase('idle');
        if (['STALE_STATE', 'INSUFFICIENT_BALANCE'].includes(error.code)) void refresh().catch(() => {});
      } else {
        setPhase('uncertain');
        setMessage('결과를 아직 확인하지 못했어요. 칩이 두 번 빠지지 않으니 같은 요청으로 다시 확인해 주세요.');
      }
    } finally {
      if (!revealing) releaseHold();
    }
  };

  const start = () => {
    if (!table || BUSY.includes(phase) || phase === 'uncertain') return;
    const reason = blockReason(bet, table.balance);
    if (reason || !bet.target) { setMessage(reason ?? ''); return; }
    void run({
      userId,
      request: { requestId: crypto.randomUUID(), target: bet.target, stake: bet.stake, expectedRoundNo: table.lastRoundNo },
    });
  };

  const retry = () => { if (pending.current && phase === 'uncertain') void run(pending.current); };

  const charge = async () => {
    if (BUSY.includes(phase)) return;
    try {
      const charged = await topUp(crypto.randomUUID());
      setTable((t) => t && { ...t, balance: charged.balanceAfter });
      setMessage(chargedText(charged));
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
      setMessage(errorText(error));
    }
  };

  const isEditable = (p: TablePhase) => !BUSY.includes(p) && p !== 'uncertain';
  const editable = isEditable(phase) && Boolean(table);
  // 칩을 눌러 실제로 더해진 금액(한도에 걸려 일부만 더해졌으면 그만큼). 되돌리기는 마지막 것부터 뺀다.
  const added = useRef<number[]>([]);
  const changeBet = (next: (b: typeof bet) => typeof bet, keepAdded = false) => {
    if (!keepAdded) added.current = [];
    betVersion.current++; setBet(next);
  };
  /** 칩 하나를 더한다. 한도나 잔액 때문에 더할 수 없으면 false. */
  const add = (amount: number) => {
    if (!editable || !table || !bet.target) return false;
    const next = addStake(bet, amount, table.balance);
    if (next.stake === bet.stake) { setMessage('베팅은 최대 10,000칩, 잔액 안에서만 걸 수 있어요.'); return false; }
    added.current.push(next.stake - bet.stake);
    setMessage('');
    changeBet(() => next, true);
    return true;
  };
  /** 마지막에 올린 칩을 뺀다. 음성으로 정한 금액이면 더미 맨 위 칩을 뺀다. */
  const undo = () => {
    if (!editable) return;
    const last = added.current.pop() ?? chipStack(bet.stake).at(-1);
    if (last) changeBet((b) => removeStake(b, last), true);
  };
  const voiceTicket = (): VoiceTicket => ({ roundNo: latest.current.table?.lastRoundNo ?? -1, version: betVersion.current });

  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    const { table: current, phase: currentPhase, bet: currentBet } = latest.current;
    if (!current || !isEditable(currentPhase)) return { message: '지금은 베팅을 바꿀 수 없어 음성 결과를 적용하지 않았어요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 판이나 베팅 선택이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    const next = applyCommand(currentBet, command);
    changeBet(() => next);
    if (command.kind === 'clear') return { message: '베팅 선택을 비웠어요.', applied: true };
    if (!command.start) return { message: '베팅 선택을 바꿨어요. 칩은 시작할 때 빠져요.', applied: true };
    const reason = blockReason(next, current.balance);
    if (reason) return { message: `시작할 수 없어요. ${reason}`, applied: true };
    return { message: '이대로 시작할지 확인해 주세요.', applied: true, start: voiceTicket() };
  };

  /** 음성으로 요청한 시작. 확인을 누르기 전에 선택이나 판이 바뀌었으면 시작하지 않는다. */
  const confirmVoiceStart = (ticket: VoiceTicket) => {
    if (isStale(ticket, voiceTicket())) { setMessage('베팅 선택이 바뀌어 음성 시작을 취소했어요. 다시 확인해 주세요.'); return; }
    start();
  };

  return {
    table, bet, phase, result, revealed, message, history, editable,
    pick: (side: Side) => editable && changeBet((b) => selectTarget(b, side), true),
    add, undo,
    reset: () => editable && changeBet(clearStake),
    start, retry, charge, voiceTicket, applyVoice, confirmVoiceStart,
    blocked: table ? blockReason(bet, table.balance) : '서버 상태를 불러오는 중이에요.',
  };
}
