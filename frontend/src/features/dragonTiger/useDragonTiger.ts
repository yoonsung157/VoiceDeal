import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, chargedText, holdChips, topUp } from '../../shared/api/client';
import { browserStorage } from '../../shared/storage';
import { useSession } from '../auth/session';
import { deal, getState, lookupDeal } from './api';
import type { DealResult, DragonTigerState } from './api';
import { playDeal, recoverPending } from './dealFlow';
import type { FlowDeps, PendingDeal } from './dealFlow';
import { chipStack } from '../baccarat/chips';
import { addChip, betList, blockReason } from './spots';
import type { Bets, Spot, Winner } from './spots';
import { isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';

export type DragonTigerPhase = 'loading' | 'idle' | 'dealing' | 'retrying' | 'revealing' | 'uncertain' | 'done' | 'offline';
const BUSY: DragonTigerPhase[] = ['loading', 'dealing', 'retrying', 'revealing'];
/** 응답이 오면 이만큼 뒤에 드래곤, 다시 REVEAL_GAP_MS 뒤에 타이거 카드를 뒤집는다. */
export const FIRST_FLIP_MS = 500;
export const REVEAL_GAP_MS = 1000;
/** 타이거 카드를 뒤집은 뒤 결과를 보여 주기까지 기다리는 시간(블랙잭 결과 지연과 같다). */
export const RESULT_DELAY_MS = 1200;

const deps: FlowDeps = {
  deal, lookup: lookupDeal, storage: browserStorage,
  wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000],
};
/** 음성 명령을 적용한 결과. start가 있으면 화면에서 한 번 더 확인한 뒤 시작한다. */
export interface VoiceOutcome { message: string; applied: boolean; start?: VoiceTicket }
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

export function useDragonTiger() {
  // 로그인한 화면에서만 쓴다. id는 새로고침 전 미확정 요청을 사용자별로 보관하는 열쇠다.
  const { me, signedOut } = useSession();
  const userId = me.id;
  const [table, setTable] = useState<DragonTigerState | null>(null);
  const [bets, setBets] = useState<Bets>({});
  // 칩을 올릴 자리(바카라처럼 자리를 먼저 고르고 칩을 던진다). 음성은 말한 자리에 바로 올린다.
  const [target, setTarget] = useState<Spot | null>(null);
  // 마지막에 던진 칩. 음성에서 금액을 말하지 않으면 이 칩만큼 올린다.
  const [chip, setChip] = useState(100);
  const [phase, setPhase] = useState<DragonTigerPhase>('loading');
  const [result, setResult] = useState<DealResult | null>(null);
  // 뒤집힌 카드 수(0: 둘 다 뒷면, 1: 드래곤, 2: 둘 다). 결과·정산은 phase가 done일 때만 보인다.
  const [revealed, setRevealed] = useState(0);
  // 결과 기록판. 이번 접속에서 끝난 판만 쌓는다(바카라와 같다).
  const [history, setHistory] = useState<Winner[]>([]);
  const [message, setMessage] = useState('');
  const pending = useRef<PendingDeal | null>(null);
  const timers = useRef<number[]>([]);
  // 로그아웃하거나 화면을 떠난 뒤 도착한 응답이 새 상태를 덮어쓰지 않게 한다.
  const generation = useRef(0);
  // 베팅이 바뀔 때마다 올린다. 말하는 동안 마우스로 바꾼 베팅을 늦게 온 음성 결과가 덮어쓰지 않게 한다.
  const betsVersion = useRef(0);
  // 되돌리기용으로 올린 순서대로 [자리, 금액]을 쌓는다. 음성·지우기·새로고침 복원으로 바뀌면 비운다.
  const added = useRef<[Spot, number][]>([]);
  // 음성 결과는 이전 렌더에서 만든 콜백으로 도착하므로 최신 상태를 ref로 읽는다.
  const latest = useRef({ table, phase, bets, chip });
  latest.current = { table, phase, bets, chip };

  // 카드 공개가 끝날 때까지 상단 잔액 갱신을 미루는 잠금. 끝나거나 요청이 실패하면 푼다.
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

  /** animate면 드래곤 → 타이거 순서로 뒤집고 잠시 뒤 결과를 보여 준다. 아니면(새로고침 복원) 바로 보여 준다. */
  const show = useCallback((done: DealResult, animate: boolean) => {
    clearTimers();
    const settled = { balance: done.balanceAfter, lastRoundNo: done.roundNo };
    setResult(done);
    const finish = () => {
      setRevealed(2); setTable(settled); setPhase('done'); releaseHold();
      setHistory((h) => [...h, done.winner]);
    };
    if (!animate) { finish(); return; }
    // 공개 중에는 베팅만 빠진 잔액(지급 전)을 보여 주어 결과가 미리 드러나지 않게 한다.
    setTable({ ...settled, balance: done.balanceAfter - done.totalPayout });
    setRevealed(0); setPhase('revealing');
    timers.current.push(window.setTimeout(() => setRevealed(1), FIRST_FLIP_MS));
    timers.current.push(window.setTimeout(() => setRevealed(2), FIRST_FLIP_MS + REVEAL_GAP_MS));
    timers.current.push(window.setTimeout(finish, FIRST_FLIP_MS + REVEAL_GAP_MS + RESULT_DELAY_MS));
  }, []);

  const load = useCallback(async (id: number) => {
    const gen = ++generation.current;
    setPhase('loading'); setResult(null); setRevealed(0); setMessage(''); pending.current = null;
    clearTimers(); releaseHold();
    try {
      const recovered = await recoverPending(deps, id);
      if (gen !== generation.current) return;
      await refresh();
      if (recovered.result) {
        show(recovered.result, false);
        setBets(Object.fromEntries(recovered.result.bets.map((b) => [b.spot, b.stake])));
        setMessage('새로고침 전에 진행한 판의 결과예요.');
      } else {
        if (recovered.pending) setMessage('이전 판 요청은 처리되지 않았어요. 칩은 그대로예요.');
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

  const run = async (request: PendingDeal) => {
    releaseHold();
    releaseChips.current = holdChips();
    let showing = false;
    const gen = generation.current;
    pending.current = request;
    clearTimers();
    setPhase('dealing'); setResult(null); setRevealed(0); setMessage('');
    try {
      const done = await playDeal(deps, request, () => { if (gen === generation.current) setPhase('retrying'); });
      if (gen !== generation.current) return;
      pending.current = null;
      showing = true;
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
      if (!showing) releaseHold();
    }
  };

  const isEditable = (p: DragonTigerPhase) => !BUSY.includes(p) && p !== 'uncertain';
  const editable = isEditable(phase) && Boolean(table);

  /** 지난 결과가 보이는 중에 베팅을 바꾸면 결과 강조를 지우고 새 판으로 본다. */
  const changeBets = (next: Bets, keepAdded = false) => {
    if (!keepAdded) added.current = [];
    betsVersion.current++;
    setBets(next);
    setResult(null); setRevealed(0);
    if (latest.current.phase === 'done') setPhase('idle');
  };

  /** 칩을 올릴 자리를 고른다. 칩은 아래 칩 줄에서 던진다. */
  const pick = (spot: Spot) => { if (editable) { setTarget(spot); setMessage(''); } };
  /** 고른 자리에 칩 하나를 더한다. 자리가 없거나 한도를 넘으면 false(칩이 날아가지 않는다). */
  const add = (amount: number) => {
    if (!editable || !target) return false;
    const next = addChip(bets, target, amount);
    if (!next) { setMessage('한 판 합계는 10,000칩까지예요.'); return false; }
    added.current.push([target, next[target]! - (bets[target] ?? 0)]);
    setChip(amount); setMessage('');
    changeBets(next, true);
    return true;
  };
  /** 마지막에 올린 칩을 뺀다. 기록이 없으면(음성으로 정한 금액 등) 고른 자리 더미의 맨 위 칩을 뺀다. */
  const undo = () => {
    if (!editable) return;
    const last = added.current.pop() ?? (target && bets[target] ? [target, chipStack(bets[target]!).at(-1)!] as [Spot, number] : null);
    if (!last) return;
    const [spot, amount] = last;
    const left = (bets[spot] ?? 0) - amount;
    const next = { ...bets };
    if (left > 0) next[spot] = left; else delete next[spot];
    changeBets(next, true);
  };
  const clear = () => { if (editable) { changeBets({}); setMessage(''); } };

  const start = () => {
    if (!table || !editable) return;
    const reason = blockReason(bets, table.balance);
    if (reason) { setMessage(reason); return; }
    void run({ userId, request: { requestId: crypto.randomUUID(), bets: betList(bets), expectedRoundNo: table.lastRoundNo } });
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

  const voiceTicket = (): VoiceTicket => ({ roundNo: latest.current.table?.lastRoundNo ?? -1, version: betsVersion.current });

  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    const { table: current, phase: currentPhase, bets: currentBets, chip: currentChip } = latest.current;
    if (!current || !isEditable(currentPhase)) return { message: '지금은 베팅을 바꿀 수 없어 음성 결과를 적용하지 않았어요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 베팅이나 판이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    let next = currentBets;
    if (command.spot) {
      const placed = addChip(currentBets, command.spot, command.stake ?? currentChip);
      if (!placed) return { message: '한 판 합계는 10,000칩까지라 더 올릴 수 없어요.', applied: false };
      next = placed;
      changeBets(next);
      setTarget(command.spot);
    }
    if (!command.start) return { message: '칩을 올렸어요. 칩은 시작할 때 빠져요.', applied: true };
    const reason = blockReason(next, current.balance);
    if (reason) return { message: `시작할 수 없어요. ${reason}`, applied: Boolean(command.spot) };
    return { message: '이대로 시작할지 확인해 주세요.', applied: true, start: voiceTicket() };
  };

  /** 음성으로 요청한 시작. 확인을 누르기 전에 베팅이나 판 번호가 바뀌었으면 시작하지 않는다. */
  const confirmVoiceStart = (ticket: VoiceTicket) => {
    if (isStale(ticket, voiceTicket())) { setMessage('베팅이 바뀌어 음성 시작을 취소했어요. 다시 확인해 주세요.'); return; }
    start();
  };

  return {
    table, bets, target, chip, phase, result, revealed, history, message, editable,
    pick, add, undo, clear, start, retry, charge, voiceTicket, applyVoice, confirmVoiceStart,
    blocked: table ? blockReason(bets, table.balance) : '서버 상태를 불러오는 중이에요.',
  };
}
