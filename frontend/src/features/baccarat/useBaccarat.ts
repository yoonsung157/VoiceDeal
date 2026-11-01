import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, createDevUser, topUp } from '../../shared/api/client';
import { DEV_USER_KEY, browserStorage, readDevUserId } from '../../shared/storage';
import { getState, lookupRound, startRound } from './api';
import type { RoundResult, Side, TableState } from './api';
import { EMPTY_BET, addStake, blockReason, clearStake, removeStake, selectTarget } from './betting';
import { revealOrder } from './cards';
import { chipStack } from './chips';
import { applyCommand, isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';
import { playRound, recoverPending } from './roundFlow';
import type { FlowDeps, PendingRound } from './roundFlow';

export type TablePhase = 'loading' | 'needUser' | 'idle' | 'starting' | 'retrying' | 'uncertain' | 'revealing' | 'done' | 'offline';
const BUSY: TablePhase[] = ['loading', 'starting', 'retrying', 'revealing'];
const REVEAL_MS = 450;

const deps: FlowDeps = {
  start: startRound, lookup: lookupRound, storage: browserStorage,
  wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000],
};
/** 음성 명령을 적용한 결과. start가 있으면 화면에서 한 번 더 확인한 뒤 시작한다. */
export interface VoiceOutcome { message: string; applied: boolean; start?: VoiceTicket }
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

export function useBaccarat() {
  const [userId, setUserId] = useState<number | null>(null);
  const [table, setTable] = useState<TableState | null>(null);
  const [bet, setBet] = useState(EMPTY_BET);
  const [phase, setPhase] = useState<TablePhase>('loading');
  const [result, setResult] = useState<RoundResult | null>(null);
  const [revealed, setRevealed] = useState(0);
  const [message, setMessage] = useState('');
  const [history, setHistory] = useState<Side[]>([]);
  const pending = useRef<PendingRound | null>(null);
  const timers = useRef<number[]>([]);
  // 사용자를 바꾸거나 화면을 떠난 뒤 도착한 응답이 새 상태를 덮어쓰지 않게 한다.
  const generation = useRef(0);
  // 베팅 선택이 바뀔 때마다 올린다. 말하는 동안 마우스로 바꾼 선택을 늦게 온 음성 결과가 덮어쓰지 않게 한다.
  const betVersion = useRef(0);
  // 음성 결과는 이전 렌더에서 만든 콜백으로 도착하므로 최신 상태를 ref로 읽는다.
  const latest = useRef({ table, phase, bet });
  latest.current = { table, phase, bet };

  const clearTimers = () => { timers.current.forEach(clearTimeout); timers.current = []; };
  useEffect(() => clearTimers, []);

  const refresh = useCallback(async (id: number) => {
    const gen = generation.current;
    const state = await getState(id);
    if (gen === generation.current) setTable(state);
    return state;
  }, []);

  const show = useCallback((round: RoundResult, animate: boolean) => {
    clearTimers();
    setResult(round);
    setHistory((list) => [...list, round.winner].slice(-12));
    setTable({ balance: round.balanceAfter, lastRoundNo: round.roundNo });
    if (latest.current.bet.stake > round.balanceAfter) { betVersion.current++; setBet(clearStake); }
    const steps = revealOrder(round).length;
    if (!animate) { setRevealed(steps); setPhase('done'); return; }
    setRevealed(0);
    setPhase('revealing');
    for (let i = 1; i <= steps; i++) {
      timers.current.push(window.setTimeout(() => {
        setRevealed(i);
        if (i === steps) setPhase('done');
      }, i * REVEAL_MS));
    }
  }, []);

  const load = useCallback(async (id: number) => {
    const gen = ++generation.current;
    setPhase('loading'); setResult(null); setHistory([]); setMessage(''); pending.current = null;
    try {
      const recovered = await recoverPending(deps, id);
      if (gen !== generation.current) return;
      await refresh(id);
      if (recovered.result) {
        show(recovered.result, false);
        setMessage('새로고침 전에 진행한 게임 결과예요.');
      } else {
        if (recovered.pending) setMessage('이전 게임 요청은 처리되지 않았어요. 칩은 그대로예요.');
        setPhase('idle');
      }
    } catch (error) {
      if (gen !== generation.current) return;
      if (error instanceof ApiError && error.code === 'USER_NOT_FOUND') {
        browserStorage.remove(DEV_USER_KEY); setUserId(null); setPhase('needUser');
        setMessage('저장된 개발용 사용자가 서버에 없어요. 새로 만들어 주세요.');
      } else { setPhase('offline'); setMessage(errorText(error)); }
    }
  }, [refresh, show]);

  useEffect(() => {
    const id = readDevUserId();
    setUserId(id);
    if (id) void load(id); else setPhase('needUser');
    return () => { generation.current++; };
  }, [load]);

  const createUser = async (nickname: string) => {
    setPhase('loading');
    try {
      const user = await createDevUser(nickname);
      browserStorage.set(DEV_USER_KEY, String(user.userId));
      setUserId(user.userId);
      await load(user.userId);
    } catch (error) { setPhase('needUser'); setMessage(errorText(error)); }
  };

  const run = async (round: PendingRound) => {
    const gen = generation.current;
    pending.current = round;
    setPhase('starting'); setMessage('');
    try {
      const done = await playRound(deps, round, () => { if (gen === generation.current) setPhase('retrying'); });
      if (gen !== generation.current) return;
      pending.current = null;
      show(done, true);
    } catch (error) {
      if (gen !== generation.current) return;
      if (error instanceof ApiError) {
        pending.current = null;
        setMessage(error.message);
        setPhase('idle');
        if (['STALE_STATE', 'INSUFFICIENT_BALANCE'].includes(error.code)) void refresh(round.userId).catch(() => {});
      } else {
        setPhase('uncertain');
        setMessage('결과를 아직 확인하지 못했어요. 칩이 두 번 빠지지 않으니 같은 요청으로 다시 확인해 주세요.');
      }
    }
  };

  const start = () => {
    if (!userId || !table || BUSY.includes(phase) || phase === 'uncertain') return;
    const reason = blockReason(bet, table.balance);
    if (reason || !bet.target) { setMessage(reason ?? ''); return; }
    void run({
      userId,
      request: { requestId: crypto.randomUUID(), target: bet.target, stake: bet.stake, expectedRoundNo: table.lastRoundNo },
    });
  };

  const retry = () => { if (pending.current && phase === 'uncertain') void run(pending.current); };

  const charge = async () => {
    if (!userId || BUSY.includes(phase)) return;
    try {
      const charged = await topUp(userId, crypto.randomUUID());
      setTable((t) => t && { ...t, balance: charged.balanceAfter });
      setMessage('10,000칩을 충전했어요.');
    } catch (error) { setMessage(errorText(error)); }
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
    userId, table, bet, phase, result, revealed, message, history, editable,
    pick: (side: Side) => editable && changeBet((b) => selectTarget(b, side), true),
    add, undo,
    reset: () => editable && changeBet(clearStake),
    start, retry, charge, createUser, voiceTicket, applyVoice, confirmVoiceStart,
    switchUser: () => { generation.current++; clearTimers(); browserStorage.remove(DEV_USER_KEY); setUserId(null); setTable(null); setResult(null); setPhase('needUser'); setMessage(''); },
    blocked: table ? blockReason(bet, table.balance) : '서버 상태를 불러오는 중이에요.',
  };
}
