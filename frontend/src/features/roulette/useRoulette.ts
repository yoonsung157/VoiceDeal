import { useCallback, useEffect, useRef, useState } from 'react';
import { playSound } from '../../shared/sound/engine';
import { playSequence, useKeySound } from '../../shared/sound/useSound';
import { ApiError, holdChips, onToppedUp } from '../../shared/api/client';
import { onServerBack } from '../../shared/api/serverBack';
import { browserStorage } from '../../shared/storage';
import { useSession } from '../auth/session';
import { getState, lookupSpin, spin } from './api';
import type { RouletteState, SpinResult } from './api';
import { blockReason, toBets, total } from './board';
import type { Layout, Spot } from './board';
import { playSpin, recoverPending } from './spinFlow';
import type { FlowDeps, PendingSpin } from './spinFlow';
import { isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';

export type RoulettePhase = 'loading' | 'idle' | 'spinning' | 'retrying' | 'uncertain' | 'rolling' | 'done' | 'offline';
const BUSY: RoulettePhase[] = ['loading', 'spinning', 'retrying', 'rolling'];
/** 휠이 돌다 멈추는 시간. styles.css의 .wheel-disc transition과 같다. */
export const ROLL_MS = 4200;
/** 이번 접속에서 기억하는 최근 결과 수. */
const HISTORY = 12;

const deps: FlowDeps = {
  spin, lookup: lookupSpin, storage: browserStorage,
  wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000],
};
/** 음성 명령을 적용한 결과. spin이 있으면 화면에서 한 번 더 확인한 뒤 돌린다. */
export interface VoiceOutcome { message: string; applied: boolean; spin?: VoiceTicket }
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';
const reducedMotion = () => window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;
const toLayout = (result: SpinResult): Layout => Object.fromEntries(result.bets.map((bet) => [bet.spot, bet.amount]));

export function useRoulette() {
  // 로그인한 화면에서만 쓴다. id는 새로고침 전 미확정 요청을 사용자별로 보관하는 열쇠다.
  const { me, signedOut } = useSession();
  const userId = me.id;
  const [table, setTable] = useState<RouletteState | null>(null);
  const [layout, setLayout] = useState<Layout>({});
  /** 칩을 놓은 순서. 되돌리기는 마지막 칩부터 뺀다. */
  const [placed, setPlaced] = useState<{ spot: Spot; amount: number }[]>([]);
  const [phase, setPhase] = useState<RoulettePhase>('loading');
  const [result, setResult] = useState<SpinResult | null>(null);
  const [history, setHistory] = useState<number[]>([]);
  const [message, setMessage] = useState('');
  const pending = useRef<PendingSpin | null>(null);
  const timer = useRef<number | null>(null);
  // 로그아웃하거나 화면을 떠난 뒤 도착한 응답이 새 상태를 덮어쓰지 않게 한다.
  const generation = useRef(0);
  // 판의 베팅이 바뀔 때마다 올린다. 말하는 동안 손으로 바꾼 베팅을 늦게 온 음성 결과가 덮어쓰지 않게 한다.
  const layoutVersion = useRef(0);
  // 음성 결과는 이전 렌더에서 만든 콜백으로 도착하므로 최신 상태를 ref로 읽는다.
  const latest = useRef({ table, phase, layout });
  latest.current = { table, phase, layout };

  // 휠이 멈출 때까지 상단 잔액 갱신을 미루는 잠금. 멈추거나 실패하면 푼다.
  const releaseChips = useRef<(() => void) | null>(null);
  const releaseHold = () => { releaseChips.current?.(); releaseChips.current = null; };
  const clearTimer = () => { if (timer.current !== null) clearTimeout(timer.current); timer.current = null; };
  useEffect(() => () => { clearTimer(); releaseHold(); }, []);

  const refresh = useCallback(async () => {
    const gen = generation.current;
    const state = await getState();
    if (gen === generation.current) setTable(state);
    return state;
  }, []);

  const show = useCallback((done: SpinResult, animate: boolean) => {
    clearTimer();
    setResult(done);
    const settled = { balance: done.balanceAfter, lastRoundNo: done.roundNo };
    const finish = () => {
      setTable(settled); setPhase('done'); releaseHold();
      setHistory((list) => [done.number, ...list].slice(0, HISTORY));
    };
    if (!animate || reducedMotion()) { finish(); return; }
    // 휠이 도는 동안에는 베팅 합계만 빠진 잔액(지급 전)을 보여 주고, 멈출 때 지급을 반영한다.
    setTable({ ...settled, balance: done.balanceAfter - done.payout });
    setPhase('rolling');
    timer.current = window.setTimeout(finish, ROLL_MS);
  }, []);

  const replaceLayout = (next: Layout) => {
    layoutVersion.current++;
    setLayout(next);
    setPlaced(Object.entries(next).map(([spot, amount]) => ({ spot: spot as Spot, amount })));
  };

  const load = useCallback(async (id: number) => {
    const gen = ++generation.current;
    setPhase('loading'); setResult(null); setMessage(''); pending.current = null;
    clearTimer(); releaseHold();
    try {
      const recovered = await recoverPending(deps, id);
      if (gen !== generation.current) return;
      await refresh();
      if (recovered.result) {
        show(recovered.result, false);
        replaceLayout(toLayout(recovered.result));
        setMessage('새로고침 전에 돌린 결과예요.');
      } else {
        if (recovered.pending) setMessage('이전 요청은 처리되지 않았어요. 칩은 그대로예요.');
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
    let rolling = false;
    const gen = generation.current;
    pending.current = request;
    clearTimer();
    setPhase('spinning'); setMessage('');
    try {
      const done = await playSpin(deps, request, () => { if (gen === generation.current) setPhase('retrying'); });
      if (gen !== generation.current) return;
      pending.current = null;
      rolling = true;
      show(done, true);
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
      if (!rolling) releaseHold();
    }
  };

  const isEditable = (p: RoulettePhase) => !BUSY.includes(p) && p !== 'uncertain';
  const editable = isEditable(phase) && Boolean(table);

  const start = () => {
    if (!table || !editable) return;
    const reason = blockReason(layout, table.balance);
    if (reason) { setMessage(reason); return; }
    playSound('betPlaced');
    void run({ userId, request: { requestId: crypto.randomUUID(), bets: toBets(layout), expectedRoundNo: table.lastRoundNo } });
  };

  const retry = () => { if (pending.current && phase === 'uncertain') void run(pending.current); };

  // 상단 잔액의 충전 버튼으로 충전하면 이 화면의 잔액도 맞춘다.
  useEffect(() => onToppedUp((balance) => setTable((t) => t && { ...t, balance })), []);

  /** 자리에 칩 하나를 올린다. 한 판 합계를 넘으면 올리지 않는다. */
  const place = (spot: Spot, amount: number): boolean => {
    if (!editable) return false;
    if (total(layout) + amount > (table?.balance ?? 0)) { setMessage('잔액 안에서만 걸 수 있어요.'); return false; }
    layoutVersion.current++;
    setLayout((current) => ({ ...current, [spot]: (current[spot] ?? 0) + amount }));
    setPlaced((list) => [...list, { spot, amount }]);
    setMessage('');
    return true;
  };

  const undo = () => {
    if (!editable || !placed.length) return;
    const last = placed[placed.length - 1];
    layoutVersion.current++;
    setPlaced(placed.slice(0, -1));
    setLayout((current) => {
      const left = (current[last.spot] ?? 0) - last.amount;
      const { [last.spot]: _removed, ...rest } = current;
      return left > 0 ? { ...current, [last.spot]: left } : rest;
    });
    setMessage('');
  };

  const clear = () => { if (editable) { replaceLayout({}); setMessage(''); } };

  const voiceTicket = (): VoiceTicket => ({ roundNo: latest.current.table?.lastRoundNo ?? -1, version: layoutVersion.current });

  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    const { table: current, phase: currentPhase, layout: currentLayout } = latest.current;
    if (!current || !isEditable(currentPhase)) return { message: '지금은 베팅을 바꿀 수 없어 음성 결과를 적용하지 않았어요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 판이나 베팅이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    if (command.kind === 'clear') { replaceLayout({}); return { message: '판의 칩을 모두 내렸어요.', applied: true }; }
    // 말한 자리는 그 금액으로 바꾸고 나머지 자리는 그대로 둔다.
    const next = { ...currentLayout };
    for (const bet of command.bets) next[bet.spot] = bet.amount;
    if (total(next) > current.balance) return { message: '한 판 합계가 잔액을 넘어 적용하지 않았어요.', applied: false };
    if (command.bets.length) replaceLayout(next);
    if (!command.spin) return { message: '판에 칩을 올렸어요. 칩은 돌릴 때 빠져요.', applied: true };
    const reason = blockReason(next, current.balance);
    if (reason) return { message: `돌릴 수 없어요. ${reason}`, applied: command.bets.length > 0 };
    return { message: '돌리기를 요청했어요.', applied: true, spin: voiceTicket() };
  };

  /** 음성으로 요청한 돌리기. 보내기 전에 베팅이나 판 번호가 바뀌었으면 돌리지 않는다. */
  const confirmVoiceSpin = (ticket: VoiceTicket) => {
    if (isStale(ticket, voiceTicket())) { setMessage('베팅이 바뀌어 음성 돌리기를 취소했어요. 다시 말해 주세요.'); return; }
    start();
  };

  useEffect(() => phase === 'rolling' ? playSequence('wheelSpin', 3, 1400) : undefined, [phase]);
  useKeySound(phase === 'done' ? result?.requestId : null, 'ballDrop');
  useKeySound(phase === 'done' && result && result.payout === 0 ? `${result.requestId}-lose` : null, 'lose');
  return {
    table, layout, phase, result, history, message, editable, total: total(layout), canUndo: placed.length > 0,
    place, undo, clear, start, retry, voiceTicket, applyVoice, confirmVoiceSpin,
    blocked: table ? blockReason(layout, table.balance) : '서버 상태를 불러오는 중이에요.',
  };
}
