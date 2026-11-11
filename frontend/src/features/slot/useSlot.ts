import { useCallback, useEffect, useRef, useState } from 'react';
import { playSound } from '../../shared/sound/engine';
import { useGrowSound, useKeySound } from '../../shared/sound/useSound';
import { ApiError, holdChips, onToppedUp } from '../../shared/api/client';
import { onServerBack } from '../../shared/api/serverBack';
import { browserStorage } from '../../shared/storage';
import { useSession } from '../auth/session';
import { getState, lookupSpin, spin } from './api';
import type { SlotState, SpinResult } from './api';
import { MIN_STAKE, blockReason, stepStake } from './paytable';
import { playSpin, recoverPending } from './spinFlow';
import type { FlowDeps, PendingSpin } from './spinFlow';
import { isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';

export type SlotPhase = 'loading' | 'idle' | 'spinning' | 'retrying' | 'uncertain' | 'stopping' | 'done' | 'offline';
const BUSY: SlotPhase[] = ['loading', 'spinning', 'retrying', 'stopping'];
/** 응답이 빨라도 릴이 이만큼은 돈 뒤 멈추기 시작한다. */
const MIN_SPIN_MS = 700;
const STOP_GAP_MS = 380;

const deps: FlowDeps = {
  spin, lookup: lookupSpin, storage: browserStorage,
  wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000],
};
/** 음성 명령을 적용한 결과. spin이 있으면 화면에서 한 번 더 확인한 뒤 돌린다. */
export interface VoiceOutcome { message: string; applied: boolean; spin?: VoiceTicket }
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

export function useSlot() {
  // 로그인한 화면에서만 쓴다. id는 새로고침 전 미확정 요청을 사용자별로 보관하는 열쇠다.
  const { me, signedOut } = useSession();
  const userId = me.id;
  const [table, setTable] = useState<SlotState | null>(null);
  const [stake, setStake] = useState(MIN_STAKE);
  const [phase, setPhase] = useState<SlotPhase>('loading');
  const [result, setResult] = useState<SpinResult | null>(null);
  /** 멈춘 릴 수(0~3). 결과가 있으면 그만큼 결과 그림을 보여 주고 나머지는 돌고 있다. */
  const [stopped, setStopped] = useState(0);
  const [message, setMessage] = useState('');
  const pending = useRef<PendingSpin | null>(null);
  const timers = useRef<number[]>([]);
  // 로그아웃하거나 화면을 떠난 뒤 도착한 응답이 새 상태를 덮어쓰지 않게 한다.
  const generation = useRef(0);
  // 금액이 바뀔 때마다 올린다. 말하는 동안 마우스로 바꾼 금액을 늦게 온 음성 결과가 덮어쓰지 않게 한다.
  const stakeVersion = useRef(0);
  // 음성 결과는 이전 렌더에서 만든 콜백으로 도착하므로 최신 상태를 ref로 읽는다.
  const latest = useRef({ table, phase, stake });
  latest.current = { table, phase, stake };

  // 릴이 모두 멈출 때까지 상단 잔액 갱신을 미루는 잠금. 다 멈추거나 스핀이 실패하면 푼다.
  const releaseChips = useRef<(() => void) | null>(null);
  const releaseHold = () => { releaseChips.current?.(); releaseChips.current = null; };
  const clearTimers = () => { timers.current.forEach(clearTimeout); timers.current = []; };
  useEffect(() => () => { clearTimers(); releaseHold(); }, []);

  const refresh = useCallback(async () => {
    const gen = generation.current;
    const state = await getState();
    if (gen === generation.current) setTable(state);
    return state;
  }, []);

  const show = useCallback((done: SpinResult, delayMs: number | null) => {
    clearTimers();
    setResult(done);
    const settled = { balance: done.balanceAfter, lastRoundNo: done.roundNo };
    if (delayMs === null) { setTable(settled); setStopped(3); setPhase('done'); releaseHold(); return; }
    // 릴이 도는 동안에는 스핀 금액만 빠진 잔액(지급 전)을 보여 주고, 마지막 릴이 멈출 때 지급을 반영한다.
    setTable({ ...settled, balance: done.balanceAfter - done.payout });
    setStopped(0);
    setPhase('stopping');
    for (let reel = 1; reel <= 3; reel++) {
      timers.current.push(window.setTimeout(() => {
        setStopped(reel);
        if (reel === 3) { setPhase('done'); setTable(settled); releaseHold(); }
      }, delayMs + reel * STOP_GAP_MS));
    }
  }, []);

  const load = useCallback(async (id: number) => {
    const gen = ++generation.current;
    setPhase('loading'); setResult(null); setStopped(0); setMessage(''); pending.current = null;
    clearTimers(); releaseHold();
    try {
      const recovered = await recoverPending(deps, id);
      if (gen !== generation.current) return;
      await refresh();
      if (recovered.result) {
        show(recovered.result, null);
        setMessage('새로고침 전에 돌린 스핀 결과예요.');
      } else {
        if (recovered.pending) setMessage('이전 스핀 요청은 처리되지 않았어요. 칩은 그대로예요.');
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
  // 처음 불러오다 서버에 연결하지 못했으면(배포·재시작 중) 서버가 돌아올 때 다시 불러온다.
  useEffect(() => phase === 'offline' ? onServerBack(() => { void load(userId); }) : undefined, [phase, load, userId]);

  const run = async (request: PendingSpin) => {
    releaseHold();
    releaseChips.current = holdChips();
    let stopping = false;
    const gen = generation.current;
    const startedAt = Date.now();
    pending.current = request;
    clearTimers();
    setPhase('spinning'); setStopped(0); setMessage('');
    try {
      const done = await playSpin(deps, request, () => { if (gen === generation.current) setPhase('retrying'); });
      if (gen !== generation.current) return;
      pending.current = null;
      stopping = true;
      show(done, Math.max(0, MIN_SPIN_MS - (Date.now() - startedAt)));
    } catch (error) {
      if (gen !== generation.current) return;
      if (error instanceof ApiError) {
        pending.current = null;
        if (error.status === 401) { signedOut(); return; }
        setMessage(error.message);
        setResult(null);
        setPhase('idle');
        if (['STALE_STATE', 'INSUFFICIENT_BALANCE'].includes(error.code)) void refresh().catch(() => {});
      } else {
        setPhase('uncertain');
        setMessage('결과를 아직 확인하지 못했어요. 칩이 두 번 빠지지 않으니 같은 요청으로 다시 확인해 주세요.');
      }
    } finally {
      if (!stopping) releaseHold();
    }
  };

  const isEditable = (p: SlotPhase) => !BUSY.includes(p) && p !== 'uncertain';
  const editable = isEditable(phase) && Boolean(table);

  const start = () => {
    if (!table || !editable) return;
    const reason = blockReason(stake, table.balance);
    if (reason) { setMessage(reason); return; }
    playSound('lever');
    void run({ userId, request: { requestId: crypto.randomUUID(), stake, expectedRoundNo: table.lastRoundNo } });
  };

  const retry = () => { if (pending.current && phase === 'uncertain') void run(pending.current); };

  // 상단 잔액의 충전 버튼으로 충전하면 이 화면의 잔액도 맞춘다.
  useEffect(() => onToppedUp((balance) => setTable((t) => t && { ...t, balance })), []);

  const changeStake = (next: number) => { if (editable) { stakeVersion.current++; setStake(next); setMessage(''); } };
  const voiceTicket = (): VoiceTicket => ({ roundNo: latest.current.table?.lastRoundNo ?? -1, version: stakeVersion.current });

  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    const { table: current, phase: currentPhase, stake: currentStake } = latest.current;
    if (!current || !isEditable(currentPhase)) return { message: '지금은 금액을 바꿀 수 없어 음성 결과를 적용하지 않았어요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 스핀이나 금액이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    const next = command.stake ?? currentStake;
    if (command.stake !== null) { stakeVersion.current++; setStake(next); }
    if (!command.spin) return { message: '스핀 금액을 바꿨어요. 칩은 스핀할 때 빠져요.', applied: true };
    const reason = blockReason(next, current.balance);
    if (reason) return { message: `스핀할 수 없어요. ${reason}`, applied: true };
    return { message: '스핀을 요청했어요.', applied: true, spin: voiceTicket() };
  };

  /** 음성으로 요청한 스핀. 보내기 전에 금액이나 스핀 번호가 바뀌었으면 돌리지 않는다. */
  const confirmVoiceSpin = (ticket: VoiceTicket) => {
    if (isStale(ticket, voiceTicket())) { setMessage('금액이 바뀌어 음성 스핀을 취소했어요. 다시 말해 주세요.'); return; }
    start();
  };

  useGrowSound(phase === 'stopping' || phase === 'done' ? stopped : 0, 'reelStop', result?.requestId);
  const close = Boolean(result && result.reels[0][1] === result.reels[1][1]);
  useKeySound(phase === 'stopping' && stopped === 2 && close ? result?.requestId : null, 'reelTension');
  useKeySound(phase === 'done' ? result?.requestId : null, !result ? null : result.totalMultiplier >= 100 ? 'jackpot' : result.lineWins.length ? 'lineWin' : result.payout === 0 ? 'lose' : null);
  return {
    table, stake, phase, result, stopped, message, editable,
    setStake: changeStake,
    step: (delta: number) => changeStake(stepStake(stake, delta)),
    start, retry, voiceTicket, applyVoice, confirmVoiceSpin,
    blocked: table ? blockReason(stake, table.balance) : '서버 상태를 불러오는 중이에요.',
  };
}
