import { useRef, useState } from 'react';
import { useChipHold, useLiveTable } from '../liveTable/useLiveTable';
import { sinceSettled } from '../liveTable/api';
import type { MyBet } from '../liveTable/api';
import { isBaccaratRound } from './api';
import type { BaccaratRound, Side } from './api';
import { EMPTY_BET, SIDE_LABELS, addStake, blockReason, clearStake, removeStake, selectTarget } from './betting';
import type { BetSelection } from './betting';
import { revealOrder } from './cards';
import { BIG_CHIP_VALUES, chipStack } from './chips';
import { applyCommand, isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';

/**
 * loading: 처음 읽는 중, idle: 다음 판 준비(쉬는 중), betting: 베팅 받는 중, placed: 이번 판에 걸었음(마감 전 취소 가능),
 * closing: 베팅 마감·배분 중, revealing: 카드 공개 중, done: 결과, offline: 서버 연결 안 됨.
 */
export type TablePhase = 'loading' | 'idle' | 'betting' | 'placed' | 'closing' | 'revealing' | 'done' | 'offline';
/** 카드 한 장 공개 간격(서버 BaccaratTableRules.REVEAL_MS와 같게). 서버가 결과를 낸 시각부터 센다. */
export const REVEAL_MS = 1300;
/** 공개가 끝난 뒤 화면 가운데에 결과를 띄워 두는 시간(서버 RESULT_MS와 같게). 끝나면 다음 판이 열린다. */
export const RESULT_SHOW_MS = 2500;

/** 음성 명령을 적용한 결과. */
export interface VoiceOutcome { message: string; applied: boolean }

/** 결과가 나온 뒤 지난 시간으로 공개된 카드 수를 정한다. 새로고침해도 서버 시각 기준이라 같은 자리에서 이어진다. */
export function revealedCards(result: BaccaratRound, elapsedMs: number | null): number {
  const steps = revealOrder(result).length;
  return elapsedMs === null ? steps : Math.min(steps, Math.floor(elapsedMs / REVEAL_MS));
}

/** 공유 바카라 테이블. 판은 서버가 돌리고, 화면은 고른 자리·금액을 베팅 시간 안에 보내거나 취소한다. */
export function useBaccarat() {
  const live = useLiveTable('baccarat', isBaccaratRound);
  const { view } = live;
  const [bet, setBet] = useState<BetSelection>(EMPTY_BET);
  // 베팅 선택이 바뀔 때마다 올린다. 말하는 동안 마우스로 바꾼 선택을 늦게 온 음성 결과가 덮어쓰지 않게 한다.
  const betVersion = useRef(0);
  // 칩을 눌러 실제로 더해진 금액. 되돌리기는 마지막 것부터 뺀다.
  const added = useRef<number[]>([]);

  const result = view?.result ?? null;
  const elapsed = sinceSettled(view?.settledAt ?? null, live.serverNow);
  const revealed = result ? (view?.phase === 'SHOWING' ? revealedCards(result, elapsed) : revealOrder(result).length) : 0;
  const myBet: MyBet | null = view?.myBets[0] ?? null;
  const phase: TablePhase = !view ? (live.offline ? 'offline' : 'loading')
    : view.phase === 'BETTING' ? (myBet ? 'placed' : view.phaseEndsAt && Date.parse(view.phaseEndsAt) > live.serverNow ? 'betting' : 'closing')
      : view.phase === 'CLOSING' ? 'closing'
        : view.phase === 'SHOWING' && result ? (revealed < revealOrder(result).length ? 'revealing' : 'done')
          : 'idle';
  useChipHold(phase === 'revealing' && myBet !== null);

  const balance = view?.balance ?? 0;
  // 자리·금액은 언제든 골라 둘 수 있고(다음 판 준비), 보내기는 베팅 시간에만 된다. 이번 판에 건 뒤에는 취소해야 바꿀 수 있다.
  const editable = Boolean(view) && phase !== 'placed' && !live.busy;
  const blocked = phase === 'betting' ? blockReason(bet, balance) : null;
  const latest = useRef({ phase, bet, view });
  latest.current = { phase, bet, view };

  const changeBet = (next: (b: BetSelection) => BetSelection, keepAdded = false) => {
    if (!keepAdded) added.current = [];
    betVersion.current++; setBet(next);
  };
  /** 칩 하나를 더한다. 한도나 잔액 때문에 더할 수 없으면 false. */
  const add = (amount: number) => {
    if (!editable || !bet.target) return false;
    const next = addStake(bet, amount, balance);
    if (next.stake === bet.stake) { live.setMessage('잔액 안에서만 걸 수 있어요.'); return false; }
    added.current.push(next.stake - bet.stake);
    live.setMessage('');
    changeBet(() => next, true);
    return true;
  };
  const undo = () => {
    if (!editable) return;
    const last = added.current.pop() ?? chipStack(bet.stake, BIG_CHIP_VALUES).at(-1);
    if (last) changeBet((b) => removeStake(b, last), true);
  };

  const sendBet = (selection: BetSelection) => {
    const reason = blockReason(selection, latest.current.view?.balance ?? 0);
    if (reason || !selection.target) { live.setMessage(reason ?? ''); return; }
    void live.place([{ spot: selection.target, stake: selection.stake }],
      `${SIDE_LABELS[selection.target]}에 ${selection.stake.toLocaleString('ko-KR')}칩을 걸었어요. 마감 전에는 취소할 수 있어요.`);
  };
  const place = () => { if (phase === 'betting') sendBet(bet); };
  const cancel = () => { if (phase === 'placed') void live.cancel(); };

  const voiceTicket = (): VoiceTicket => ({ roundNo: latest.current.view?.roundId ?? -1, version: betVersion.current });

  /** 음성: 자리·금액을 말하면 베팅 시간에는 바로 걸고, 아니면 선택만 바꿔 둔다. "취소"는 건 베팅을 물린다. */
  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    const { phase: currentPhase, bet: currentBet } = latest.current;
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    if (command.kind === 'clear') {
      if (currentPhase === 'placed') { void live.cancel(); return { message: '베팅 취소를 요청했어요.', applied: true }; }
      changeBet(() => EMPTY_BET);
      return { message: '베팅 선택을 비웠어요.', applied: true };
    }
    if (currentPhase === 'placed') return { message: '이번 판에 이미 걸었어요. 바꾸려면 “취소”라고 말한 뒤 다시 걸어 주세요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 판이나 베팅 선택이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    const next = applyCommand(currentBet, command);
    changeBet(() => next);
    if (currentPhase !== 'betting') return { message: '선택해 뒀어요. 다음 베팅 시간에 “베팅하기”를 누르거나 다시 말해 주세요.', applied: true };
    if (!next.target || next.stake === 0) return { message: '자리와 금액을 함께 말하면 바로 걸어요. 예: “뱅커 오백”.', applied: true };
    sendBet(next);
    return { message: '베팅을 보냈어요.', applied: true };
  };

  return {
    view, table: view ? { balance } : null, bet, phase, result, revealed, myBet,
    message: live.message, history: (view?.road ?? []) as Side[], editable, blocked, busy: live.busy,
    serverNow: live.serverNow, link: live.link, elapsed,
    pick: (side: Side) => editable && changeBet((b) => selectTarget(b, side), true),
    add, undo, reset: () => editable && changeBet(clearStake), place, cancel, voiceTicket, applyVoice,
  };
}
