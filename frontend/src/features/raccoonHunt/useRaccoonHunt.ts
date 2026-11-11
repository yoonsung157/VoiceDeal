import { useCallback, useEffect, useRef, useState } from 'react';
import { playSound } from '../../shared/sound/engine';
import { useEnterSound, useGrowSound, useKeySound } from '../../shared/sound/useSound';
import { ApiError, holdChips, onToppedUp } from '../../shared/api/client';
import { onServerBack } from '../../shared/api/serverBack';
import { browserStorage } from '../../shared/storage';
import { useSession } from '../auth/session';
import { getState, hunt, lookupHunt } from './api';
import type { HuntResult, RaccoonHuntState } from './api';
import { addChip, blockReason, huntPath } from './caves';
import type { Cave } from './caves';
import { playHunt, recoverPending } from './huntFlow';
import type { FlowDeps, PendingHunt } from './huntFlow';
import { isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';

export type RaccoonHuntPhase = 'loading' | 'idle' | 'playing' | 'retrying' | 'hunting' | 'uncertain' | 'done' | 'offline';
const BUSY: RaccoonHuntPhase[] = ['loading', 'playing', 'retrying', 'hunting'];
/** 너구리가 들어간 동굴 입구에서 땅굴로 내려가는 시간. */
export const ENTER_MS = 800;
/** 땅굴 속에서 다음 동굴 아래로 옮겨 가는 간격(styles.css .rh-glow 이동 시간보다 조금 길다). */
export const HOP_MS = 550;
/** 너구리가 튀어나온 뒤 결과를 보여 주기까지 기다리는 시간. */
export const RESULT_DELAY_MS = 900;
const HISTORY_LIMIT = 20;

/**
 * 연출 장면. step 0은 들어간 동굴 입구, 1~path.length는 땅굴 속 path[step-1] 동굴 아래,
 * path.length + 1은 나온 동굴 밖으로 튀어나온 모습이다.
 */
export interface Scene { path: Cave[]; step: number }

const deps: FlowDeps = {
  hunt, lookup: lookupHunt, storage: browserStorage,
  wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000],
};
/** 음성 명령을 적용한 결과. start가 있으면 화면에서 한 번 더 확인한 뒤 시작한다. */
export interface VoiceOutcome { message: string; applied: boolean; start?: VoiceTicket }
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

export function useRaccoonHunt() {
  // 로그인한 화면에서만 쓴다. id는 새로고침 전 미확정 요청을 사용자별로 보관하는 열쇠다.
  const { me, signedOut } = useSession();
  const userId = me.id;
  const [table, setTable] = useState<RaccoonHuntState | null>(null);
  const [cave, setCave] = useState<Cave | null>(null);
  const [stake, setStake] = useState(0);
  // 마지막에 던진 칩. 음성에서 금액을 말하지 않으면 이 칩만큼 올린다.
  const [chip, setChip] = useState(100);
  const [phase, setPhase] = useState<RaccoonHuntPhase>('loading');
  const [result, setResult] = useState<HuntResult | null>(null);
  const [scene, setScene] = useState<Scene | null>(null);
  // 이번 접속에서 너구리가 나온 동굴(오래된 것부터).
  const [history, setHistory] = useState<Cave[]>([]);
  const [message, setMessage] = useState('');
  const pending = useRef<PendingHunt | null>(null);
  const timers = useRef<number[]>([]);
  // 로그아웃하거나 화면을 떠난 뒤 도착한 응답이 새 상태를 덮어쓰지 않게 한다.
  const generation = useRef(0);
  // 베팅이 바뀔 때마다 올린다. 말하는 동안 마우스로 바꾼 베팅을 늦게 온 음성 결과가 덮어쓰지 않게 한다.
  const betVersion = useRef(0);
  // 되돌리기용으로 올린 칩을 순서대로 쌓는다. 음성·초기화·새로고침 복원으로 바뀌면 비운다.
  const added = useRef<number[]>([]);
  // 음성 결과는 이전 렌더에서 만든 콜백으로 도착하므로 최신 상태를 ref로 읽는다.
  const latest = useRef({ table, phase, cave, stake, chip });
  latest.current = { table, phase, cave, stake, chip };

  // 너구리가 나올 때까지 상단 잔액 갱신을 미루는 잠금. 끝나거나 요청이 실패하면 푼다.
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

  /** animate면 들어가기 → 땅굴 이동 → 튀어나오기 순서로 보여 준 뒤 결과를 낸다. 아니면(새로고침 복원) 바로 보여 준다. */
  const show = useCallback((done: HuntResult, animate: boolean) => {
    clearTimers();
    const settled = { balance: done.balanceAfter, lastRoundNo: done.roundNo };
    const path = huntPath(done.entryCave, done.exitCave, done.roundNo);
    const out = path.length + 1;
    setResult(done);
    const finish = () => {
      setScene({ path, step: out }); setTable(settled); setPhase('done'); releaseHold();
      setHistory((h) => [...h, done.exitCave].slice(-HISTORY_LIMIT));
    };
    if (!animate) { finish(); return; }
    // 연출 중에는 베팅만 빠진 잔액(지급 전)을 보여 주어 결과가 미리 드러나지 않게 한다.
    setTable({ ...settled, balance: done.balanceAfter - done.payout });
    setScene({ path, step: 0 }); setPhase('hunting');
    for (let step = 1; step <= out; step++) {
      timers.current.push(window.setTimeout(() => setScene({ path, step }), ENTER_MS + (step - 1) * HOP_MS));
    }
    timers.current.push(window.setTimeout(finish, ENTER_MS + (out - 1) * HOP_MS + RESULT_DELAY_MS));
  }, []);

  const load = useCallback(async (id: number) => {
    const gen = ++generation.current;
    setPhase('loading'); setResult(null); setScene(null); setMessage(''); pending.current = null;
    clearTimers(); releaseHold();
    try {
      const recovered = await recoverPending(deps, id);
      if (gen !== generation.current) return;
      await refresh();
      if (recovered.result) {
        show(recovered.result, false);
        setCave(recovered.result.cave); setStake(recovered.result.stake);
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
  // 처음 불러오다 서버에 연결하지 못했으면(배포·재시작 중) 서버가 돌아올 때 다시 불러온다.
  useEffect(() => phase === 'offline' ? onServerBack(() => { void load(userId); }) : undefined, [phase, load, userId]);

  const run = async (request: PendingHunt) => {
    releaseHold();
    releaseChips.current = holdChips();
    let showing = false;
    const gen = generation.current;
    pending.current = request;
    clearTimers();
    setPhase('playing'); setResult(null); setScene(null); setMessage('');
    try {
      const done = await playHunt(deps, request, () => { if (gen === generation.current) setPhase('retrying'); });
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

  const isEditable = (p: RaccoonHuntPhase) => !BUSY.includes(p) && p !== 'uncertain';
  const editable = isEditable(phase) && Boolean(table);

  /** 지난 결과가 보이는 중에 베팅을 바꾸면 결과를 지우고 새 판으로 본다. */
  const changeBet = (nextCave: Cave | null, nextStake: number, keepAdded = false) => {
    if (!keepAdded) added.current = [];
    betVersion.current++;
    setCave(nextCave); setStake(nextStake);
    setResult(null); setScene(null);
    if (latest.current.phase === 'done') setPhase('idle');
  };

  /** 너구리가 나올 동굴을 고른다. 이미 올린 칩은 새 동굴로 옮긴다. */
  const pick = (next: Cave) => { if (editable) { changeBet(next, stake, true); setMessage(''); } };
  /** 칩 하나를 더한다. 동굴을 고르지 않았거나 한도를 넘으면 false(칩이 날아가지 않는다). */
  const add = (amount: number) => {
    if (!editable || !cave) return false;
    const next = addChip(stake, amount, table?.balance ?? 0);
    if (next === null) { setMessage('잔액 안에서만 걸 수 있어요.'); return false; }
    added.current.push(next - stake);
    setChip(amount); setMessage('');
    changeBet(cave, next, true);
    return true;
  };
  /** 마지막에 올린 칩을 뺀다. 기록이 없으면(음성으로 정한 금액 등) 모두 내린다. */
  const undo = () => {
    if (!editable || stake === 0) return;
    const last = added.current.pop() ?? stake;
    changeBet(cave, Math.max(0, stake - last), true);
  };
  const clear = () => { if (editable) { changeBet(cave, 0); setMessage(''); } };

  const start = () => {
    if (!table || !editable) return;
    const reason = blockReason(cave, stake, table.balance);
    if (reason || !cave) { setMessage(reason ?? ''); return; }
    playSound('betPlaced');
    void run({ userId, request: { requestId: crypto.randomUUID(), cave, stake, expectedRoundNo: table.lastRoundNo } });
  };

  const retry = () => { if (pending.current && phase === 'uncertain') void run(pending.current); };

  // 상단 잔액의 충전 버튼으로 충전하면 이 화면의 잔액도 맞춘다.
  useEffect(() => onToppedUp((balance) => setTable((t) => t && { ...t, balance })), []);

  const voiceTicket = (): VoiceTicket => ({ roundNo: latest.current.table?.lastRoundNo ?? -1, version: betVersion.current });

  /** 동굴은 바로 고르고, 금액은 말한 금액으로 바꾸며(없으면 고른 칩만큼 올림), 시작은 확인 표식만 돌려준다. */
  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    const { table: current, phase: currentPhase, cave: currentCave, stake: currentStake, chip: currentChip } = latest.current;
    if (!current || !isEditable(currentPhase)) return { message: '지금은 베팅을 바꿀 수 없어 음성 결과를 적용하지 않았어요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 베팅이나 판이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    const nextCave = command.cave ?? currentCave;
    let nextStake = currentStake;
    if (command.stake !== null) nextStake = command.stake;
    else if (command.cave !== null && currentStake === 0) nextStake = currentChip;
    if (command.stake !== null && !nextCave) {
      return { message: '어느 동굴에 걸지 함께 말해 주세요. 예: "가운데 동굴 천".', applied: false };
    }
    const changed = nextCave !== currentCave || nextStake !== currentStake;
    if (changed) changeBet(nextCave, nextStake);
    if (!command.start) return { message: changed ? '베팅을 바꿨어요. 칩은 시작할 때 빠져요.' : '바뀐 것이 없어요.', applied: changed };
    const reason = blockReason(nextCave, nextStake, current.balance);
    if (reason) return { message: `시작할 수 없어요. ${reason}`, applied: changed };
    return { message: '시작을 요청했어요.', applied: true, start: voiceTicket() };
  };

  /** 음성으로 요청한 시작. 보내기 전에 베팅이나 판 번호가 바뀌었으면 시작하지 않는다. */
  const confirmVoiceStart = (ticket: VoiceTicket) => {
    if (isStale(ticket, voiceTicket())) { setMessage('베팅이 바뀌어 음성 시작을 취소했어요. 다시 말해 주세요.'); return; }
    start();
  };

  useEnterSound(phase, { hunting: 'dig' });
  useGrowSound(phase === 'hunting' ? scene?.step ?? 0 : 0, 'rumble', result?.requestId);
  useKeySound(phase === 'done' ? result?.requestId : null, 'pop');
  useKeySound(phase === 'done' && result?.outcome === 'LOSE' ? `${result.requestId}-lose` : null, 'lose');
  return {
    table, cave, stake, chip, phase, result, scene, history, message, editable,
    pick, add, undo, clear, start, retry, voiceTicket, applyVoice, confirmVoiceStart,
    blocked: table ? blockReason(cave, stake, table.balance) : '서버 상태를 불러오는 중이에요.',
  };
}
