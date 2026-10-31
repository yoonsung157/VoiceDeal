import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, createDevUser, topUp } from '../../shared/api/client';
import { DEV_USER_KEY, browserStorage, readDevUserId } from '../../shared/storage';
import { act, getState, startRound } from './api';
import type { Action, RoundView } from './api';
import { addStake, isNewer, sendSame, stakeBlock } from './flow';
import type { SendDeps } from './flow';

export type TablePhase = 'loading' | 'needUser' | 'ready' | 'sending' | 'retrying' | 'uncertain' | 'offline';
const BUSY: TablePhase[] = ['loading', 'sending', 'retrying'];
// 화면이 아는 판·잔액이 서버와 달라졌다는 거절. 서버 상태를 다시 읽어 맞춘다.
const RESYNC = ['STALE_STATE', 'ROUND_IN_PROGRESS', 'ROUND_FINISHED', 'ACTION_NOT_ALLOWED', 'ROUND_NOT_FOUND', 'INSUFFICIENT_BALANCE'];

const deps: SendDeps = { wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000] };
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';
interface Table { balance: number; lastRoundNo: number }

/**
 * 블랙잭 한 판의 화면 상태. 진행 중인 판은 서버(GET /api/blackjack/state)가 기준이라
 * 새로고침하면 그 판을 이어서 보여 준다. 요청은 한 번에 하나만 보내고, 응답이 불확실하면 같은 요청 ID로 다시 보낸다.
 */
export function useBlackjack() {
  const [userId, setUserId] = useState<number | null>(null);
  const [table, setTable] = useState<Table | null>(null);
  const [round, setRound] = useState<RoundView | null>(null);
  const [stake, setStake] = useState(0);
  const [phase, setPhase] = useState<TablePhase>('loading');
  const [message, setMessage] = useState('');
  const pending = useRef<((signal: AbortSignal) => Promise<RoundView>) | null>(null);
  // 사용자를 바꾸거나 화면을 떠난 뒤 도착한 응답이 새 상태를 덮어쓰지 않게 한다.
  const generation = useRef(0);
  const current = useRef(round);
  current.current = round;

  /** 지금 보여 주는 판보다 새 상태만 반영한다. */
  const apply = useCallback((view: RoundView) => {
    if (!isNewer(current.current, view)) return;
    current.current = view;
    setRound(view);
    setTable({ balance: view.balanceAfter, lastRoundNo: view.roundNo });
  }, []);

  const refresh = useCallback(async (id: number) => {
    const gen = generation.current;
    const state = await getState(id);
    if (gen !== generation.current) return;
    setTable({ balance: state.balance, lastRoundNo: state.lastRoundNo });
    if (state.round) apply(state.round);
  }, [apply]);

  const load = useCallback(async (id: number) => {
    const gen = ++generation.current;
    current.current = null;
    setPhase('loading'); setRound(null); setMessage(''); pending.current = null;
    try {
      await refresh(id);
      if (gen !== generation.current) return;
      // refresh가 current를 채운다. 위에서 null로 비웠기 때문에 타입을 다시 넓힌다.
      const resumed = current.current as RoundView | null;
      if (resumed && resumed.phase !== 'SETTLED') setMessage('진행 중이던 판을 이어서 보여 드려요.');
      // 새로고침 뒤에도 마지막 판의 베팅 금액으로 바로 다시 시작할 수 있게 한다.
      if (resumed) setStake((s) => s || resumed.baseStake);
      setPhase('ready');
    } catch (error) {
      if (gen !== generation.current) return;
      if (error instanceof ApiError && error.code === 'USER_NOT_FOUND') {
        browserStorage.remove(DEV_USER_KEY); setUserId(null); setPhase('needUser');
        setMessage('저장된 개발용 사용자가 서버에 없어요. 새로 만들어 주세요.');
      } else { setPhase('offline'); setMessage(errorText(error)); }
    }
  }, [refresh]);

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

  /** run은 요청 ID와 본문이 고정된 요청이다. 다시 확인할 때도 같은 run을 보낸다. */
  const send = async (id: number, run: (signal: AbortSignal) => Promise<RoundView>) => {
    const gen = generation.current;
    pending.current = run;
    setPhase('sending'); setMessage('');
    try {
      const view = await sendSame(deps, run, () => { if (gen === generation.current) setPhase('retrying'); });
      if (gen !== generation.current) return;
      pending.current = null;
      apply(view);
      setPhase('ready');
    } catch (error) {
      if (gen !== generation.current) return;
      if (error instanceof ApiError) {
        pending.current = null;
        setMessage(error.message);
        setPhase('ready');
        if (RESYNC.includes(error.code)) void refresh(id).catch(() => {});
      } else {
        setPhase('uncertain');
        setMessage('결과를 아직 확인하지 못했어요. 같은 요청으로 다시 확인하면 두 번 처리되지 않아요.');
      }
    }
  };

  const busy = BUSY.includes(phase) || phase === 'uncertain' || phase === 'offline';
  const inRound = Boolean(round && round.phase !== 'SETTLED');
  const canBet = !busy && !inRound && Boolean(table);
  const blocked = table ? stakeBlock(stake, table.balance) : '서버 상태를 불러오는 중이에요.';

  const start = () => {
    if (!userId || !table || !canBet || blocked) return;
    const request = { requestId: crypto.randomUUID(), stake, expectedRoundNo: table.lastRoundNo };
    void send(userId, (signal) => startRound(userId, request, signal));
  };

  const play = (action: Action) => {
    if (!userId || !round || busy || !round.allowedActions.includes(action)) return;
    const { roundId } = round;
    const request = { requestId: crypto.randomUUID(), action, expectedVersion: round.version };
    void send(userId, (signal) => act(userId, roundId, request, signal));
  };

  const retry = () => { if (userId && pending.current && phase === 'uncertain') void send(userId, pending.current); };

  const charge = async () => {
    if (!userId || !canBet) return;
    try {
      const charged = await topUp(userId, crypto.randomUUID());
      setTable((t) => t && { ...t, balance: charged.balanceAfter });
      setMessage('10,000칩을 충전했어요.');
    } catch (error) { setMessage(errorText(error)); }
  };

  return {
    userId, table, round, stake, phase, message, busy, inRound, canBet, blocked,
    add: (amount: number) => canBet && table && setStake((s) => addStake(s, amount, table.balance)),
    reset: () => canBet && setStake(0),
    start, play, retry, charge, createUser,
    reload: () => { if (userId) void load(userId); },
    switchUser: () => {
      generation.current++; browserStorage.remove(DEV_USER_KEY); current.current = null; pending.current = null;
      setUserId(null); setTable(null); setRound(null); setPhase('needUser'); setMessage('');
    },
  };
}
