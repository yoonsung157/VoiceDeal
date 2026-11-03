import { useRef, useState } from 'react';
import { sinceSettled } from '../liveTable/api';
import { useChipHold, useLiveTable } from '../liveTable/useLiveTable';
import { chipStack } from '../baccarat/chips';
import { betResults, isDragonTigerRound } from './api';
import { addChip, betList, betTotal, blockReason } from './spots';
import type { Bets, Spot, Winner } from './spots';
import { isStale } from './voiceCommand';
import type { VoiceCommand, VoiceTicket } from './voiceCommand';

/**
 * loading: 처음 읽는 중, idle: 다음 판 준비(쉬는 중), betting: 베팅 받는 중, placed: 이번 판에 걸었음(마감 전 취소 가능),
 * closing: 베팅 마감·배분 중, revealing: 카드 공개 중, done: 결과, offline: 서버 연결 안 됨.
 */
export type DragonTigerPhase = 'loading' | 'idle' | 'betting' | 'placed' | 'closing' | 'revealing' | 'done' | 'offline';
/** 결과가 나온 뒤 이만큼 지나 드래곤, 다시 REVEAL_GAP_MS 뒤에 타이거 카드를 뒤집는다(서버 DragonTigerTableRules.SHOW_MS와 같게). */
export const FIRST_FLIP_MS = 500;
export const REVEAL_GAP_MS = 1000;
/** 타이거 카드를 뒤집은 뒤 결과를 보여 주기까지 기다리는 시간. */
export const RESULT_DELAY_MS = 1200;

/** 음성 명령을 적용한 결과. */
export interface VoiceOutcome { message: string; applied: boolean }

/** 결과가 나온 뒤 지난 시간으로 뒤집힌 카드 수(0~2)와 결과를 보여도 되는지 정한다. */
export function revealState(elapsedMs: number | null): { revealed: number; done: boolean } {
  if (elapsedMs === null) return { revealed: 2, done: true };
  const revealed = elapsedMs >= FIRST_FLIP_MS + REVEAL_GAP_MS ? 2 : elapsedMs >= FIRST_FLIP_MS ? 1 : 0;
  return { revealed, done: elapsedMs >= FIRST_FLIP_MS + REVEAL_GAP_MS + RESULT_DELAY_MS };
}

/** 공유 드래곤 타이거 테이블. 판은 서버가 돌리고, 화면은 자리마다 올린 칩을 베팅 시간 안에 한 번에 보내거나 취소한다. */
export function useDragonTiger() {
  const live = useLiveTable('dragon-tiger', isDragonTigerRound);
  const { view } = live;
  const [bets, setBets] = useState<Bets>({});
  // 칩을 올릴 자리(바카라처럼 자리를 먼저 고르고 칩을 던진다). 음성은 말한 자리에 바로 올린다.
  const [target, setTarget] = useState<Spot | null>(null);
  // 마지막에 던진 칩. 음성에서 금액을 말하지 않으면 이 칩만큼 올린다.
  const [chip, setChip] = useState(100);
  // 베팅이 바뀔 때마다 올린다. 말하는 동안 마우스로 바꾼 베팅을 늦게 온 음성 결과가 덮어쓰지 않게 한다.
  const betsVersion = useRef(0);
  // 되돌리기용으로 올린 순서대로 [자리, 금액]을 쌓는다.
  const added = useRef<[Spot, number][]>([]);

  const result = view?.result ?? null;
  const shown = view?.phase === 'SHOWING' ? revealState(sinceSettled(view.settledAt, live.serverNow)) : { revealed: 2, done: true };
  const placedBets = view?.myBets ?? [];
  const placed = placedBets.length > 0;
  const phase: DragonTigerPhase = !view ? (live.offline ? 'offline' : 'loading')
    : view.phase === 'BETTING' ? (placed ? 'placed' : view.phaseEndsAt && Date.parse(view.phaseEndsAt) > live.serverNow ? 'betting' : 'closing')
      : view.phase === 'CLOSING' ? 'closing'
        : view.phase === 'SHOWING' && result ? (shown.done ? 'done' : 'revealing')
          : 'idle';
  useChipHold(phase === 'revealing' && placed);

  const balance = view?.balance ?? 0;
  const editable = Boolean(view) && phase !== 'placed' && !live.busy;
  const latest = useRef({ phase, bets, chip, view });
  latest.current = { phase, bets, chip, view };

  const changeBets = (next: Bets, keepAdded = false) => {
    if (!keepAdded) added.current = [];
    betsVersion.current++;
    setBets(next);
  };
  const pick = (spot: Spot) => { if (editable) { setTarget(spot); live.setMessage(''); } };
  /** 고른 자리에 칩 하나를 더한다. 자리가 없거나 한도를 넘으면 false(칩이 날아가지 않는다). */
  const add = (amount: number) => {
    if (!editable || !target) return false;
    const next = addChip(bets, target, amount, balance);
    if (!next) { live.setMessage('잔액 안에서만 걸 수 있어요.'); return false; }
    added.current.push([target, next[target]! - (bets[target] ?? 0)]);
    setChip(amount); live.setMessage('');
    changeBets(next, true);
    return true;
  };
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
  const clear = () => { if (editable) { changeBets({}); live.setMessage(''); } };

  const send = (selection: Bets) => {
    const reason = blockReason(selection, latest.current.view?.balance ?? 0);
    if (reason) { live.setMessage(reason); return false; }
    void live.place(betList(selection), `${betTotal(selection).toLocaleString('ko-KR')}칩을 걸었어요. 마감 전에는 취소할 수 있어요.`);
    return true;
  };
  const place = () => { if (phase === 'betting') send(bets); };
  const cancel = () => { if (phase === 'placed') void live.cancel(); };

  const voiceTicket = (): VoiceTicket => ({ roundNo: latest.current.view?.roundId ?? -1, version: betsVersion.current });

  /** 음성: 자리·금액은 칩으로 올려 두고, "걸어"·"베팅"이면 골라 둔 자리를 이번 판에 건다. "취소"는 건 베팅을 물린다. */
  const applyVoice = (command: VoiceCommand, ticket: VoiceTicket): VoiceOutcome => {
    const { phase: currentPhase, bets: currentBets, chip: currentChip } = latest.current;
    if (command.kind === 'reject') return { message: command.reason, applied: false };
    if (command.kind === 'cancel') {
      if (currentPhase === 'placed') { void live.cancel(); return { message: '베팅 취소를 요청했어요.', applied: true }; }
      return { message: '이번 판에 건 칩이 없어요.', applied: false };
    }
    if (currentPhase === 'placed') return { message: '이번 판에 이미 걸었어요. 바꾸려면 “취소”라고 말한 뒤 다시 걸어 주세요.', applied: false };
    if (isStale(ticket, voiceTicket())) return { message: '말하는 동안 베팅이나 판이 바뀌어 음성 결과를 적용하지 않았어요.', applied: false };
    let next = currentBets;
    if (command.spot) {
      const raised = addChip(currentBets, command.spot, command.stake ?? currentChip, latest.current.view?.balance ?? 0);
      if (!raised) return { message: '잔액보다 많이 걸 수 없어 더 올리지 않았어요.', applied: false };
      next = raised;
      changeBets(next);
      setTarget(command.spot);
    }
    if (!command.start) return { message: '칩을 올렸어요. “걸어”라고 말하거나 베팅하기를 누르면 걸려요.', applied: true };
    if (currentPhase !== 'betting') return { message: '지금은 베팅 시간이 아니에요. 다음 베팅 시간에 다시 말해 주세요.', applied: Boolean(command.spot) };
    return send(next) ? { message: '베팅을 보냈어요.', applied: true } : { message: '걸 수 없어요. 자리와 금액을 확인해 주세요.', applied: Boolean(command.spot) };
  };

  return {
    view, table: view ? { balance } : null, bets, target, chip, phase, result,
    revealed: shown.revealed, history: (view?.road ?? []) as Winner[], message: live.message, editable, busy: live.busy,
    serverNow: live.serverNow, link: live.link, placedBets, results: betResults(placedBets),
    blocked: phase === 'betting' ? blockReason(bets, balance) : null,
    pick, add, undo, clear, place, cancel, voiceTicket, applyVoice,
  };
}
