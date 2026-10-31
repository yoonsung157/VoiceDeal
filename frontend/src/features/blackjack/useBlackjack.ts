import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, createDevUser, topUp } from '../../shared/api/client';
import { DEV_USER_KEY, browserStorage, readDevUserId } from '../../shared/storage';
import { act, getState, startRound } from './api';
import type { Action, RoundView } from './api';
import { addStake, isNewer, sendSame, stakeBlock } from './flow';
import type { SendDeps } from './flow';
import { ACTION_LABELS, isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';

export type TablePhase = 'loading' | 'needUser' | 'ready' | 'sending' | 'retrying' | 'uncertain' | 'offline';
const BUSY: TablePhase[] = ['loading', 'sending', 'retrying'];
// 화면이 아는 판·잔액이 서버와 달라졌다는 거절. 서버 상태를 다시 읽어 맞춘다.
const RESYNC = ['STALE_STATE', 'ROUND_IN_PROGRESS', 'ROUND_FINISHED', 'ACTION_NOT_ALLOWED', 'ROUND_NOT_FOUND', 'INSUFFICIENT_BALANCE'];

const deps: SendDeps = { wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000] };
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';
interface Table { balance: number; lastRoundNo: number }
/** 음성 명령을 적용한 결과. start가 있으면 화면에서 한 번 더 확인한 뒤 시작한다. */
export interface VoiceOutcome { message: string; applied: boolean; start?: VoiceTicket }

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
  // 금액 선택이 바뀔 때마다 올린다. 말하는 동안 마우스로 바꾼 금액을 늦게 온 음성 결과가 덮어쓰지 않게 한다.
  const stakeVersion = useRef(0);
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
      if (resumed) { stakeVersion.current++; setStake((s) => s || resumed.baseStake); }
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

  const changeStake = (next: (s: number) => number) => { stakeVersion.current++; setStake(next); };
  const voiceTicket = (): VoiceTicket => ({
    roundNo: table?.lastRoundNo ?? -1, version: round?.version ?? -1, stakeVersion: stakeVersion.current,
  });

  /** 행동은 바로 보내고, 금액은 바로 바꾸며, 시작은 확인 표식만 돌려준다. */
  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    if (busy || !table) return { message: '지금은 처리 중이라 음성 결과를 적용하지 않았어요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 판이나 금액이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    if (command.kind === 'action') {
      const label = ACTION_LABELS[command.action];
      if (!round || !inRound) return { message: `${label}: 진행 중인 판이 없어 할 수 없어요.`, applied: false };
      if (!round.allowedActions.includes(command.action)) return { message: `${label}: 지금은 할 수 없는 행동이에요.`, applied: false };
      play(command.action);
      return { message: `${label} 요청을 보냈어요.`, applied: true };
    }
    if (inRound) return { message: '판이 끝난 뒤에 금액을 바꾸거나 시작할 수 있어요.', applied: false };
    if (command.kind === 'clear') { changeStake(() => 0); return { message: '베팅 금액을 비웠어요.', applied: true }; }
    const next = command.stake ?? stake;
    if (command.stake !== null) changeStake(() => next);
    if (!command.start) return { message: '베팅 금액을 바꿨어요. 칩은 시작할 때 빠져요.', applied: true };
    const reason = stakeBlock(next, table.balance);
    if (reason) return { message: `시작할 수 없어요. ${reason}`, applied: command.stake !== null };
    // 금액을 바꿨다면 stakeVersion이 이미 올랐으므로 바뀐 뒤의 표식이 나간다.
    return { message: '이대로 시작할지 확인해 주세요.', applied: true, start: voiceTicket() };
  };

  /** 음성으로 요청한 시작. 확인을 누르기 전에 금액이나 판이 바뀌었으면 시작하지 않는다. */
  const confirmVoiceStart = (ticket: VoiceTicket) => {
    if (isStale(ticket, voiceTicket())) { setMessage('금액이나 판이 바뀌어 음성 시작을 취소했어요. 다시 확인해 주세요.'); return; }
    start();
  };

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
    add: (amount: number) => canBet && table && changeStake((s) => addStake(s, amount, table.balance)),
    reset: () => canBet && changeStake(() => 0),
    start, play, retry, charge, createUser, voiceTicket, applyVoice, confirmVoiceStart,
    reload: () => { if (userId) void load(userId); },
    switchUser: () => {
      generation.current++; browserStorage.remove(DEV_USER_KEY); current.current = null; pending.current = null;
      setUserId(null); setTable(null); setRound(null); setPhase('needUser'); setMessage('');
    },
  };
}
