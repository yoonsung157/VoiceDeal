import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, createDevUser, getState, lookupRound, startRound, topUp } from './api';
import type { RoundResult, Side, TableState } from './api';
import { EMPTY_BET, addStake, blockReason, clearStake, selectTarget } from './betting';
import { DEV_USER_KEY, browserStorage, readDevUserId } from './browserStorage';
import { revealOrder } from './cards';
import { playRound, recoverPending } from './roundFlow';
import type { FlowDeps, PendingRound } from './roundFlow';

export type TablePhase = 'loading' | 'needUser' | 'idle' | 'starting' | 'retrying' | 'uncertain' | 'revealing' | 'done' | 'offline';
const BUSY: TablePhase[] = ['loading', 'starting', 'retrying', 'revealing'];
const REVEAL_MS = 450;

const deps: FlowDeps = {
  start: startRound, lookup: lookupRound, storage: browserStorage,
  wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000],
};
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
    setBet((current) => current.stake > round.balanceAfter ? clearStake(current) : current);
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

  const editable = !BUSY.includes(phase) && phase !== 'uncertain' && Boolean(table);
  return {
    userId, table, bet, phase, result, revealed, message, history, editable,
    pick: (side: Side) => editable && setBet((b) => selectTarget(b, side)),
    add: (amount: number) => editable && table && setBet((b) => addStake(b, amount, table.balance)),
    reset: () => editable && setBet(clearStake),
    start, retry, charge, createUser,
    switchUser: () => { generation.current++; clearTimers(); browserStorage.remove(DEV_USER_KEY); setUserId(null); setTable(null); setResult(null); setPhase('needUser'); setMessage(''); },
    blocked: table ? blockReason(bet, table.balance) : '서버 상태를 불러오는 중이에요.',
  };
}
