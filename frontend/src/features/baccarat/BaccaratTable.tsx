import { useRef, useState } from 'react';
import type { Card } from '../../shared/api/client';
import { cardFace, formatChips } from '../../shared/cards';
import type { BaccaratRound, Side } from './api';
import type { MyBet } from '../liveTable/api';
import { LiveStatus, spotTotalText } from '../liveTable/LiveStatus';
import { SIDE_LABELS } from './betting';
import { revealOrder, shownScore } from './cards';
import { BaccaratVoice } from './BaccaratVoice';
import { Chip, ChipRack } from './ChipRack';
import { BIG_CHIP_VALUES, chipStack } from './chips';
import { RaccoonDealer } from '../../shared/ui/RaccoonDealer';
import { bigRoad, ROAD_COLUMNS, ROAD_ROWS } from './road';
import { useBaccarat } from './useBaccarat';
import type { TablePhase } from './useBaccarat';
import { BaccaratHelp } from './BaccaratHelp';
import { useGrowSound, useKeySound } from '../../shared/sound/useSound';

const SIDES: { side: Side; payout: string }[] = [
  { side: 'PLAYER', payout: '2.00x' }, { side: 'TIE', payout: '9.00x' }, { side: 'BANKER', payout: '1.95x' },
];
const STATUS: Partial<Record<TablePhase, string>> = {
  loading: '테이블 정보를 불러오는 중', idle: '다음 판을 준비하는 중 · 자리와 칩을 미리 골라 둘 수 있어요',
  placed: '걸었어요 · 마감 전에는 취소할 수 있어요', closing: '베팅 마감 · 카드를 나누는 중',
  revealing: '카드 공개 중', done: '다음 판을 준비하는 중', offline: '서버에 연결할 수 없어요',
};
const OUTCOME: Record<string, string> = { WIN: '적중', LOSE: '미적중', PUSH: '무승부 · 원금 반환' };

/** 카드 공개가 끝난 뒤 다음 판이 열릴 때까지 결과를 화면 가운데 크게 띄운다. 누르면 그 판에서는 닫힌다. */
function useResultBanner(show: boolean, roundId: number | null) {
  const [closed, setClosed] = useState<number | null>(null);
  return [show && roundId !== null && closed !== roundId, () => setClosed(roundId)] as const;
}

/** 화면 가운데 결과. 아래쪽 결과 문구가 같은 내용을 읽어 주므로 화면 낭독기에는 숨긴다. 누르면 바로 닫힌다. */
function ResultBanner({ result, mine, onClose }: { result: BaccaratRound; mine: MyBet | null; onClose: () => void }) {
  const tie = result.winner === 'TIE';
  return <div className="result-banner-layer" aria-hidden="true">
    <div className={`result-banner result-${result.winner.toLowerCase()}`} onClick={onClose}>
      <p className="result-winner">{tie ? 'TIE' : `${result.winner} WIN`}</p>
      <p className="result-korean">{tie ? '무승부' : `${SIDE_LABELS[result.winner]} 승리`}</p>
      <p className="result-score"><span className="score-player">P {result.playerScore}</span> : <span className="score-banker">{result.bankerScore} B</span></p>
      {mine?.outcome && <p className={`result-mine outcome-${mine.outcome.toLowerCase()}`}>
        {OUTCOME[mine.outcome]}{(mine.payout ?? 0) > 0 && ` · ${formatChips(mine.payout!)}칩 지급`}</p>}
    </div>
  </div>;
}

/** 베팅 자리. 누르면 이 자리를 베팅 대상으로 고른다. */
function BetZone({ side, payout, selected, stake, winner, disabled, total, onPick, stackRef }: {
  side: Side; payout: string; selected: boolean; stake: number; winner: boolean; disabled: boolean; total: string | null;
  onPick: () => void; stackRef: (el: HTMLElement | null) => void;
}) {
  const stack = selected ? chipStack(stake, BIG_CHIP_VALUES) : [];
  return <button type="button" role="radio" aria-checked={selected} aria-label={`${SIDE_LABELS[side]} ${payout}`}
    className={`bet-zone zone-${side.toLowerCase()}${selected ? ' selected' : ''}${winner ? ' winner' : ''}`}
    disabled={disabled} onClick={onPick}>
    <span className="zone-name">{side}</span><b>{payout}</b><small>{SIDE_LABELS[side]}</small>
    {/* 칩 더미와 금액은 글자 위에 겹쳐 띄워 자리를 고르거나 칩을 올려도 글자가 움직이지 않는다.
        맨 위 칩은 금액이 바뀔 때마다 새로 그려 날아온 칩이 내려앉는 연출을 한다. */}
    <span className="chip-stack" ref={stackRef}>
      {stack.map((value, i) => <Chip key={i === stack.length - 1 ? `top-${stake}` : i} value={value} mini />)}
    </span>
    {stake > 0 && selected && <span className="zone-stake">{formatChips(stake)}칩</span>}
    {total && <span className="zone-total">{total}</span>}
  </button>;
}

/**
 * 테이블 오른쪽 위 결과 기록판. 같은 쪽 연속은 세로 한 줄, 타이는 앞 칸의 숫자로 표시한다.
 * 빈 칸까지 그린 고정 격자에 왼쪽부터 채우고, 줄이 넘치면 가장 최근 줄들만 보인다.
 */
function ResultRoad({ history }: { history: Side[] }) {
  const filled = bigRoad(history).slice(-ROAD_COLUMNS);
  const columns = Array.from({ length: ROAD_COLUMNS }, (_, c) =>
    Array.from({ length: ROAD_ROWS }, (_, r) => filled[c]?.[r] ?? null));
  return <div className="road" role="img" aria-label={history.length
    ? `결과 기록 ${history.length}판: ${history.map((side) => SIDE_LABELS[side]).join(', ')}` : '결과 기록 없음'}>
    <p className="road-title">ROAD</p>
    <div className="road-grid">
      {columns.map((column, c) => <div key={c} className="road-column">
        {column.map((cell, r) => <span key={r} className={`road-cell${cell?.side ? ` road-${cell.side.toLowerCase()}` : ''}`}>
          {cell?.side && <i className="road-mark" />}
          {cell && cell.ties > 0 && <b className="road-tie">{cell.ties}</b>}
        </span>)}
      </div>)}
    </div>
  </div>;
}

/**
 * 한쪽 카드 3칸. 세 번째 카드를 받는지 미리 드러나지 않게 3칸 모두 뒤집어 두고(2026-11-03 사용자 결정), 받은 카드만 차례로 연다.
 * 공개가 다 끝난 뒤에야 받지 않은 세 번째 칸을 흐리게 바꾼다.
 */
function Hand({ title, side, cards, score, shown, winner, finished }: {
  title: string; side: 'player' | 'banker'; cards: Card[]; score: number | null; shown: Set<string>; winner: boolean; finished: boolean;
}) {
  return <div className={`hand hand-${side}${winner ? ' winner' : ''}`}>
    <p className="hand-title">{title}{score !== null && <b> · {score}</b>}{winner && <span className="win-tag">WIN</span>}</p>
    <div className="hand-cards">
      {[0, 1, 2].map((i) => {
        const card = cards[i];
        if (card && shown.has(`${side}-${i}`)) {
          const face = cardFace(card);
          return <div key={i} className={`card face${face.red ? ' red' : ''}`} aria-label={face.label}><span>{face.rank}</span><span>{face.suit}</span></div>;
        }
        return <div key={i} className={`card back${finished && !card ? ' unused' : ''}`} aria-hidden="true" />;
      })}
    </div>
  </div>;
}

export function BaccaratTable() {
  const game = useBaccarat();
  const stacks = useRef<Partial<Record<Side, HTMLElement | null>>>({});
  const { view, bet, result, phase, myBet } = game;
  const shown = new Set(result ? revealOrder(result).slice(0, game.revealed).map((s) => `${s.side}-${s.index}`) : []);
  const finished = (phase === 'done' || phase === 'idle') && result;
  const status = phase === 'betting' ? (game.blocked ?? '베팅하기를 누르면 바로 걸려요') : STATUS[phase] ?? '';
  const wins = (side: Side) => Boolean(finished && result.winner === side);
  const [banner, closeBanner] = useResultBanner(phase === 'done' && view?.phase === 'SHOWING', view?.roundId ?? null);
  // 소리: 카드가 한 장 열릴 때마다(세 번째 카드는 무겁게), 가운데 결과가 뜰 때 건 판을 졌으면 짐 소리(이기면 상단 잔액이 오를 때 칩 소리).
  useGrowSound(shown.size, shown.size >= 5 ? 'cardHeavy' : 'cardFlip', view?.roundId);
  useKeySound(banner ? view?.roundId : null, myBet && (myBet.payout ?? 0) === 0 ? 'lose' : null);
  // 이번 판에 건 뒤에는 건 자리·금액을, 아니면 고르는 중인 선택을 자리에 올려 보여 준다.
  const placedSide = myBet?.spot as Side | undefined;
  const zoneStake = (side: Side) => myBet ? (placedSide === side ? myBet.stake : 0) : bet.target === side ? bet.stake : 0;

  return <section className="baccarat" aria-labelledby="baccarat-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">LIVE TABLE · 8-DECK SHOE · 모두 같은 판</p>
        <div className="title-row"><h2 id="baccarat-title">바카라 (Baccarat)</h2><BaccaratHelp /></div>
      </div>
    </div>
    <LiveStatus view={view} serverNow={game.serverNow} link={game.link} revealing={phase === 'revealing'} />

    <div className="bac-layout">
    <div className="felt bac-felt">
      <ResultRoad history={game.history} />
      <RaccoonDealer dealing={phase === 'revealing' || phase === 'closing'} />
      <div className="spots" role="radiogroup" aria-label="베팅 대상">
        <Hand title="PLAYER" side="player" cards={result?.playerCards ?? []} shown={shown}
          score={result && shownScore(result.playerCards, 'player', shown)} winner={wins('PLAYER')} finished={Boolean(finished)} />
        <Hand title="BANKER" side="banker" cards={result?.bankerCards ?? []} shown={shown}
          score={result && shownScore(result.bankerCards, 'banker', shown)} winner={wins('BANKER')} finished={Boolean(finished)} />
        {SIDES.map(({ side, payout }) => <BetZone key={side} side={side} payout={payout}
          selected={myBet ? placedSide === side : bet.target === side} stake={zoneStake(side)} winner={wins(side)}
          disabled={!game.editable} total={spotTotalText(view, side)} onPick={() => game.pick(side)}
          stackRef={(el) => { stacks.current[side] = el; }} />)}
      </div>
    </div>

    {banner && result && <ResultBanner result={result} mine={myBet} onClose={closeBanner} />}

    <div className="bac-controls">
    {finished && <p className={`outcome${myBet?.outcome ? ` outcome-${myBet.outcome.toLowerCase()}` : ''}`} role="status">
      {result.winner === 'TIE' ? '무승부' : `${SIDE_LABELS[result.winner]} 승리`}
      {myBet?.outcome && <> · {SIDE_LABELS[myBet.spot as Side]} {formatChips(myBet.stake)}칩 {OUTCOME[myBet.outcome]}
        {(myBet.payout ?? 0) > 0 && <> · {formatChips(myBet.payout!)}칩 지급</>}</>}
    </p>}

    <p className="label bac-chips-label">CHIPS · <b className="stake">{formatChips(myBet ? myBet.stake : bet.stake)}칩</b> <span className="muted">
      {myBet ? `${SIDE_LABELS[myBet.spot as Side]}에 걸었어요` : bet.target ? `${SIDE_LABELS[bet.target]}에 걸기 (100칩부터 · 잔액까지)` : '베팅할 곳을 먼저 골라 주세요'}</span></p>
    <div className="chip-rack bac-chip-rack">
      <ChipRack values={BIG_CHIP_VALUES} disabled={!game.editable || !bet.target} onAdd={game.add}
        target={() => (bet.target && stacks.current[bet.target]) || null} />
      <button type="button" className="ghost" disabled={!game.editable || bet.stake === 0} onClick={game.undo}>되돌리기</button>
      <button type="button" className="ghost" disabled={!game.editable || bet.stake === 0} onClick={game.reset}>초기화</button>
    </div>

    <div className="table-actions">
      {phase === 'placed'
        ? <button type="button" className="cancel" disabled={game.busy} onClick={game.cancel}>베팅 취소</button>
        : <button type="button" className="primary" disabled={phase !== 'betting' || game.busy || Boolean(game.blocked)} onClick={game.place}>
          {game.busy ? '보내는 중…' : phase === 'betting' ? '베팅하기' : '베팅 시간을 기다리는 중'}</button>}
      <span role="status" className="table-status">{game.message || status}</span>
    </div>
    </div>
    </div>

    <BaccaratVoice game={game} />

    {/* 기록이 없어도(불러오는 중·새 슈) 칸을 남겨, 기록이 들어올 때 화면이 늘어나지 않게 한다. */}
    <div className="bead" aria-label="이 슈의 승리 기록">
      <p className="label">BEAD PLATE ROADMAP{view ? ` · 슈 ${view.shoeNo}` : ''}</p>
      <div className="bead-row">{game.history.map((side, i) => <span key={i} className={`bead-dot bead-${side.toLowerCase()}`}>{side[0]}</span>)}</div>
    </div>
  </section>;
}
