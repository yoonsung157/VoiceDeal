import { useCallback, useEffect, useRef, useState } from 'react';
import { playSound } from '../../shared/sound/engine';
import { useEnterSound, useKeySound } from '../../shared/sound/useSound';
import { ApiError, holdChips, onToppedUp } from '../../shared/api/client';
import { onServerBack } from '../../shared/api/serverBack';
import { browserStorage } from '../../shared/storage';
import { useSession } from '../auth/session';
import { getState, lookupRoll, roll } from './api';
import type { RollResult, SicBoState } from './api';
import { playRoll, recoverPending } from './rollFlow';
import type { FlowDeps, PendingRoll } from './rollFlow';
import { CHIPS, addChip, betList, blockReason } from './spots';
import type { Bets, Spot } from './spots';
import { isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';

export type SicBoPhase = 'loading' | 'idle' | 'rolling' | 'retrying' | 'uncertain' | 'done' | 'offline';
const BUSY: SicBoPhase[] = ['loading', 'rolling', 'retrying'];
/** 응답이 빨라도 주사위가 이만큼은 구른 뒤 멈춘다. */
const MIN_ROLL_MS = 1200;

const deps: FlowDeps = {
  roll, lookup: lookupRoll, storage: browserStorage,
  wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000],
};
/** 음성 명령을 적용한 결과. roll이 있으면 화면에서 한 번 더 확인한 뒤 굴린다. */
export interface VoiceOutcome { message: string; applied: boolean; roll?: VoiceTicket }
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

export function useSicBo() {
  // 로그인한 화면에서만 쓴다. id는 새로고침 전 미확정 요청을 사용자별로 보관하는 열쇠다.
  const { me, signedOut } = useSession();
  const userId = me.id;
  const [table, setTable] = useState<SicBoState | null>(null);
  const [bets, setBets] = useState<Bets>({});
  const [chip, setChip] = useState(CHIPS[0]);
  const [phase, setPhase] = useState<SicBoPhase>('loading');
  const [result, setResult] = useState<RollResult | null>(null);
  const [message, setMessage] = useState('');
  const pending = useRef<PendingRoll | null>(null);
  const timer = useRef<number | null>(null);
  // 로그아웃하거나 화면을 떠난 뒤 도착한 응답이 새 상태를 덮어쓰지 않게 한다.
  const generation = useRef(0);
  // 베팅이 바뀔 때마다 올린다. 말하는 동안 마우스로 바꾼 베팅을 늦게 온 음성 결과가 덮어쓰지 않게 한다.
  const betsVersion = useRef(0);
  // 음성 결과는 이전 렌더에서 만든 콜백으로 도착하므로 최신 상태를 ref로 읽는다.
  const latest = useRef({ table, phase, bets, chip });
  latest.current = { table, phase, bets, chip };

  // 주사위가 멈출 때까지 상단 잔액 갱신을 미루는 잠금. 멈추거나 요청이 실패하면 푼다.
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

  const show = useCallback((done: RollResult, delayMs: number | null) => {
    clearTimer();
    const settled = { balance: done.balanceAfter, lastRoundNo: done.roundNo };
    const finish = () => { setResult(done); setTable(settled); setPhase('done'); releaseHold(); };
    if (delayMs === null) { finish(); return; }
    // 구르는 동안에는 베팅만 빠진 잔액(지급 전)을 보여 주고, 주사위가 멈출 때 지급을 반영한다.
    setTable({ ...settled, balance: done.balanceAfter - done.totalPayout });
    timer.current = window.setTimeout(finish, delayMs);
  }, []);

  const load = useCallback(async (id: number) => {
    const gen = ++generation.current;
    setPhase('loading'); setResult(null); setMessage(''); pending.current = null;
    clearTimer(); releaseHold();
    try {
      const recovered = await recoverPending(deps, id);
      if (gen !== generation.current) return;
      await refresh();
      if (recovered.result) {
        show(recovered.result, null);
        setBets(Object.fromEntries(recovered.result.bets.map((b) => [b.spot, b.stake])));
        setMessage('새로고침 전에 굴린 결과예요.');
      } else {
        if (recovered.pending) setMessage('이전 굴리기 요청은 처리되지 않았어요. 칩은 그대로예요.');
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

  const run = async (request: PendingRoll) => {
    releaseHold();
    releaseChips.current = holdChips();
    let showing = false;
    const gen = generation.current;
    const startedAt = Date.now();
    pending.current = request;
    clearTimer();
    setPhase('rolling'); setResult(null); setMessage('');
    try {
      const done = await playRoll(deps, request, () => { if (gen === generation.current) setPhase('retrying'); });
      if (gen !== generation.current) return;
      pending.current = null;
      showing = true;
      show(done, Math.max(0, MIN_ROLL_MS - (Date.now() - startedAt)));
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

  const isEditable = (p: SicBoPhase) => !BUSY.includes(p) && p !== 'uncertain';
  const editable = isEditable(phase) && Boolean(table);

  /** 지난 결과가 보이는 중에 베팅을 바꾸면 결과 강조를 지우고 새 판으로 본다. */
  const changeBets = (next: Bets) => {
    betsVersion.current++;
    setBets(next);
    setResult(null);
    if (latest.current.phase === 'done') setPhase('idle');
  };

  const place = (spot: Spot) => {
    if (!editable) return;
    const next = addChip(bets, spot, chip, table?.balance ?? 0);
    if (!next) { setMessage('잔액 안에서만 걸 수 있어요.'); return; }
    changeBets(next); setMessage('');
  };
  const clear = () => { if (editable) { changeBets({}); setMessage(''); } };

  const start = () => {
    if (!table || !editable) return;
    const reason = blockReason(bets, table.balance);
    if (reason) { setMessage(reason); return; }
    playSound('betPlaced');
    void run({ userId, request: { requestId: crypto.randomUUID(), bets: betList(bets), expectedRoundNo: table.lastRoundNo } });
  };

  const retry = () => { if (pending.current && phase === 'uncertain') void run(pending.current); };

  // 상단 잔액의 충전 버튼으로 충전하면 이 화면의 잔액도 맞춘다.
  useEffect(() => onToppedUp((balance) => setTable((t) => t && { ...t, balance })), []);

  const voiceTicket = (): VoiceTicket => ({ roundNo: latest.current.table?.lastRoundNo ?? -1, version: betsVersion.current });

  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    const { table: current, phase: currentPhase, bets: currentBets, chip: currentChip } = latest.current;
    if (!current || !isEditable(currentPhase)) return { message: '지금은 베팅을 바꿀 수 없어 음성 결과를 적용하지 않았어요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 베팅이나 판이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    let next = currentBets;
    if (command.spot) {
      const placed = addChip(currentBets, command.spot, command.stake ?? currentChip, current.balance);
      if (!placed) return { message: '잔액보다 많이 걸 수 없어 더 올리지 않았어요.', applied: false };
      next = placed;
      changeBets(next);
    }
    if (!command.roll) return { message: '칩을 올렸어요. 칩은 굴릴 때 빠져요.', applied: true };
    const reason = blockReason(next, current.balance);
    if (reason) return { message: `굴릴 수 없어요. ${reason}`, applied: Boolean(command.spot) };
    return { message: '굴리기를 요청했어요.', applied: true, roll: voiceTicket() };
  };

  /** 음성으로 요청한 굴리기. 보내기 전에 베팅이나 판 번호가 바뀌었으면 굴리지 않는다. */
  const confirmVoiceRoll = (ticket: VoiceTicket) => {
    if (isStale(ticket, voiceTicket())) { setMessage('베팅이 바뀌어 음성 굴리기를 취소했어요. 다시 말해 주세요.'); return; }
    start();
  };

  useEnterSound(phase, { rolling: 'diceShake' });
  useKeySound(phase === 'done' ? result?.requestId : null, 'diceLand');
  useKeySound(phase === 'done' && result ? `${result.requestId}-after` : null, result?.triple ? 'triple' : result && result.totalPayout === 0 ? 'lose' : null);
  return {
    table, bets, chip, phase, result, message, editable,
    setChip: (next: number) => { if (editable) setChip(next); },
    place, clear, start, retry, voiceTicket, applyVoice, confirmVoiceRoll,
    blocked: table ? blockReason(bets, table.balance) : '서버 상태를 불러오는 중이에요.',
  };
}
