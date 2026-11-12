import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, holdChips, onToppedUp, UncertainError } from '../../shared/api/client';
import { onServerBack } from '../../shared/api/serverBack';
import { sendSame } from '../../shared/api/retry';
import { browserStorage } from '../../shared/storage';
import { useSession } from '../auth/session';
import { getSqueezeState } from './api';
import type { SqueezeGame, SqueezeState, SqueezeTarget } from './api';
import { OPEN } from './pips';
import type { SqueezeStage } from './pips';
import { playSound } from '../../shared/sound/engine';
import { useGrowSound, useKeySound } from '../../shared/sound/useSound';
import { revealMs } from '../../shared/revealSpeed';

export type SqueezePhase = 'loading' | 'idle' | 'sending' | 'retrying' | 'uncertain' | 'dealing' | 'squeezing' | 'done' | 'offline';
const BUSY: SqueezePhase[] = ['loading', 'sending', 'retrying', 'dealing', 'squeezing'];
/** 조이지 않는 카드를 한 장씩 뒤집는 간격. */
export const DEAL_MS = 900;
const HISTORY_LIMIT = 30;

/** 카드 자리: PLAYER·BANKER·DRAGON·TIGER 쪽의 index번째(0부터) 카드. */
export interface Slot { side: SqueezeTarget['side']; index: number }
export const slotKey = (slot: Slot) => `${slot.side}-${slot.index}`;

interface Base { requestId: string; expectedRoundNo: number }
interface Played { requestId: string; roundNo: number; balanceAfter: number; squeeze: SqueezeTarget }

/** 게임마다 다른 부분: 요청 보내기·조회, 자동으로 여는 카드 순서(조일 카드 제외), 지급액, 결과 기록에 올릴 승자. */
export interface SqueezeConfig<Q extends Base, R extends Played> {
  game: SqueezeGame;
  send: (request: Q, signal?: AbortSignal) => Promise<R>;
  lookup: (requestId: string) => Promise<R | null>;
  dealOrder: (result: R) => Slot[];
  payout: (result: R) => number;
  winner: (result: R) => string;
}

const sendDeps = { wait: (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000] };
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

/**
 * 스퀴즈 한 판의 진행(두 게임 공통). 딜을 누르면 서버가 결과·정산을 한 번에 저장하고, 화면은 조일 카드를 뺀 카드를
 * 차례로 연 뒤 조일 카드를 내가 단계별로(또는 바로) 연다. 다 열 때까지 결과와 지급 뒤 잔액은 보이지 않는다.
 * 응답이 불확실하면 같은 요청 ID로 다시 보내고, 새로고침 전 요청은 사용자별로 보관해 결과를 찾아 바로 보여 준다.
 */
export function useSqueeze<Q extends Base, R extends Played>(config: SqueezeConfig<Q, R>) {
  const { me, signedOut } = useSession();
  const userId = me.id;
  const [table, setTable] = useState<SqueezeState | null>(null);
  const [phase, setPhase] = useState<SqueezePhase>('loading');
  const [result, setResult] = useState<R | null>(null);
  const [revealed, setRevealed] = useState<Set<string>>(new Set());
  const [stage, setStage] = useState<SqueezeStage>(0);
  const [history, setHistory] = useState<string[]>([]);
  const [message, setMessage] = useState('');
  const pending = useRef<Q | null>(null);
  const timers = useRef<number[]>([]);
  const generation = useRef(0);
  const cfg = useRef(config);
  cfg.current = config;
  // 다 열 때까지 상단 잔액 갱신을 미루는 잠금.
  const releaseChips = useRef<(() => void) | null>(null);
  const releaseHold = () => { releaseChips.current?.(); releaseChips.current = null; };
  const clearTimers = () => { timers.current.forEach(clearTimeout); timers.current = []; };
  useEffect(() => () => { clearTimers(); releaseHold(); }, []);

  const pendingKey = `voicedeal.squeeze.${config.game}.pending.${userId}`;

  const refresh = useCallback(async () => {
    const gen = generation.current;
    const state = await getSqueezeState(cfg.current.game);
    if (gen === generation.current) setTable(state);
    return state;
  }, []);

  const finish = useCallback((done: R) => {
    clearTimers();
    setStage(OPEN);
    setRevealed(new Set([...cfg.current.dealOrder(done), done.squeeze].map(slotKey)));
    setTable({ balance: done.balanceAfter, lastRoundNo: done.roundNo });
    setHistory((h) => [...h, cfg.current.winner(done)].slice(-HISTORY_LIMIT));
    setPhase('done');
    releaseHold();
  }, []);

  /** animate면 조이지 않는 카드를 차례로 연 뒤 조이기를 기다린다. 아니면(새로고침 복원) 바로 다 연다. */
  const show = useCallback((done: R, animate: boolean) => {
    clearTimers();
    setResult(done);
    if (!animate) { finish(done); return; }
    const order = cfg.current.dealOrder(done);
    setRevealed(new Set()); setStage(0); setPhase('dealing');
    // 다 열기 전에는 베팅만 빠진 잔액을 보여 주어 결과가 미리 드러나지 않게 한다.
    setTable({ balance: done.balanceAfter - cfg.current.payout(done), lastRoundNo: done.roundNo });
    const dealMs = revealMs(DEAL_MS);
    order.forEach((slot, i) => timers.current.push(window.setTimeout(
      () => setRevealed((shown) => new Set(shown).add(slotKey(slot))), (i + 1) * dealMs)));
    timers.current.push(window.setTimeout(() => setPhase('squeezing'), (order.length + 1) * dealMs));
  }, [finish]);

  const load = useCallback(async () => {
    const gen = ++generation.current;
    setPhase('loading'); setResult(null); setMessage(''); clearTimers(); releaseHold(); pending.current = null;
    try {
      let recovered: R | null = null;
      const saved = browserStorage.get(pendingKey);
      if (saved) {
        try {
          const request = JSON.parse(saved) as Q;
          recovered = await cfg.current.lookup(request.requestId);
          if (!recovered) setMessage('이전 판 요청은 처리되지 않았어요. 칩은 그대로예요.');
        } catch (error) {
          if (error instanceof ApiError) throw error;
        }
        browserStorage.remove(pendingKey);
      }
      if (gen !== generation.current) return;
      await refresh();
      if (gen !== generation.current) return;
      if (recovered) { show(recovered, false); setMessage('새로고침 전에 진행한 판의 결과예요.'); } else setPhase('idle');
    } catch (error) {
      if (gen !== generation.current) return;
      if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
      setPhase('offline'); setMessage(errorText(error));
    }
  }, [pendingKey, refresh, show, signedOut]);

  useEffect(() => {
    void load();
    return () => { generation.current++; };
  }, [load]);
  // 처음 불러오다 서버에 연결하지 못했으면(배포·재시작 중) 서버가 돌아올 때 다시 불러온다.
  useEffect(() => phase === 'offline' ? onServerBack(() => { void load(); }) : undefined, [phase, load]);

  useEffect(() => onToppedUp((balance) => setTable((t) => t && { ...t, balance })), []);

  const run = async (request: Q) => {
    releaseHold();
    releaseChips.current = holdChips();
    let showing = false;
    const gen = generation.current;
    pending.current = request;
    browserStorage.set(pendingKey, JSON.stringify(request));
    clearTimers();
    setPhase('sending'); setResult(null); setRevealed(new Set()); setStage(0); setMessage('');
    try {
      const done = await sendSame(sendDeps, (signal) => cfg.current.send(request, signal),
        () => { if (gen === generation.current) setPhase('retrying'); });
      browserStorage.remove(pendingKey);
      if (gen !== generation.current) return;
      pending.current = null;
      showing = true;
      show(done, true);
    } catch (error) {
      if (gen !== generation.current) return;
      if (error instanceof ApiError) {
        browserStorage.remove(pendingKey);
        pending.current = null;
        if (error.status === 401) { signedOut(); return; }
        setMessage(error.message); setPhase('idle');
        if (['STALE_STATE', 'INSUFFICIENT_BALANCE'].includes(error.code)) void refresh().catch(() => {});
      } else {
        setPhase('uncertain');
        setMessage(error instanceof UncertainError
          ? '결과를 아직 확인하지 못했어요. 칩이 두 번 빠지지 않으니 같은 요청으로 다시 확인해 주세요.' : errorText(error));
      }
    } finally {
      if (!showing) releaseHold();
    }
  };

  const editable = Boolean(table) && !BUSY.includes(phase) && phase !== 'uncertain';

  /** 새 판. make는 지금 판 번호와 새 요청 ID로 요청을 만든다. */
  const play = (make: (requestId: string, expectedRoundNo: number) => Q) => {
    if (!editable || !table) return;
    playSound('betPlaced');
    void run(make(crypto.randomUUID(), table.lastRoundNo));
  };
  const retry = () => { if (pending.current && phase === 'uncertain') void run(pending.current); };

  const openSound = (done: R) => { playSound('cardHeavy'); if (cfg.current.payout(done) === 0) playSound('lose'); };
  /** 조이기 한 단계: 세로로 본 뒤 옆으로 돌리고, 옆으로 돌린 뒤에는 카드를 뒤집고 결과를 보여 준다. */
  const advance = () => {
    if (phase !== 'squeezing' || !result) return;
    if (stage === 0) setStage(1); else { openSound(result); finish(result); }
  };
  /** 남은 단계를 건너뛰고 바로 연다. */
  const openNow = () => { if (phase === 'squeezing' && result) { openSound(result); finish(result); } };
  // 소리: 자동으로 여는 카드마다 한 장씩, 옆으로 돌릴 때, 직접 다 열었을 때(무게 있는 뒤집기 + 지면 짐 소리).
  useGrowSound(phase === 'dealing' ? revealed.size : 0, 'cardFlip', result?.requestId);
  useKeySound(phase === 'squeezing' && stage === 1 ? result?.requestId : null, 'cardDeal');

  return { table, phase, result, revealed, stage, history, message, editable, play, retry, advance, openNow, setMessage };
}
