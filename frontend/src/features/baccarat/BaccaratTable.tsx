import { useEffect, useRef, useState } from 'react';
import type { Card } from '../../shared/api/client';
import { cardFace, formatChips } from '../../shared/cards';
import type { RoundResult, Side } from './api';
import { SIDE_LABELS, TOP_UP_BELOW } from './betting';
import { revealOrder, shownScore } from './cards';
import { BaccaratVoice } from './BaccaratVoice';
import { Chip, ChipRack } from './ChipRack';
import { chipStack } from './chips';
import { RaccoonDealer } from '../../shared/ui/RaccoonDealer';
import { bigRoad, ROAD_COLUMNS, ROAD_ROWS } from './road';
import { RESULT_SHOW_MS, useBaccarat } from './useBaccarat';
import type { TablePhase } from './useBaccarat';
import { BaccaratHelp } from './BaccaratHelp';

const SIDES: { side: Side; payout: string }[] = [
  { side: 'PLAYER', payout: '2.00x' }, { side: 'TIE', payout: '9.00x' }, { side: 'BANKER', payout: '1.95x' },
];
const STATUS: Partial<Record<TablePhase, string>> = {
  loading: '테이블 정보를 불러오는 중', starting: '베팅 접수 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  revealing: '카드 공개 중', offline: '서버에 연결할 수 없어요',
};
const OUTCOME: Record<string, string> = { WIN: '적중', LOSE: '미적중', PUSH: '무승부 · 원금 반환' };

/** 카드 공개가 끝난 판의 결과를 화면 가운데 크게 잠시 띄운다. 새로고침으로 되찾은 결과나 다음 판이 시작되면 띄우지 않는다. */
function useResultBanner(phase: TablePhase, result: RoundResult | null) {
  const [banner, setBanner] = useState<RoundResult | null>(null);
  const previous = useRef(phase);
  useEffect(() => {
    const was = previous.current;
    previous.current = phase;
    if (phase !== 'done') { setBanner(null); return; }
    if (was !== 'revealing' || !result) return;
    setBanner(result);
    const timer = window.setTimeout(() => setBanner(null), RESULT_SHOW_MS);
    return () => window.clearTimeout(timer);
  }, [phase, result]);
  return [banner, () => setBanner(null)] as const;
}

/** 화면 가운데 결과. 아래쪽 결과 문구가 같은 내용을 읽어 주므로 화면 낭독기에는 숨긴다. 누르면 바로 닫힌다. */
function ResultBanner({ result, onClose }: { result: RoundResult; onClose: () => void }) {
  const tie = result.winner === 'TIE';
  return <div className="result-banner-layer" aria-hidden="true">
    <div className={`result-banner result-${result.winner.toLowerCase()}`} onClick={onClose}>
      <p className="result-winner">{tie ? 'TIE' : `${result.winner} WIN`}</p>
      <p className="result-korean">{tie ? '무승부' : `${SIDE_LABELS[result.winner]} 승리`}</p>
      <p className="result-score"><span className="score-player">P {result.playerScore}</span> : <span className="score-banker">{result.bankerScore} B</span></p>
      <p className={`result-mine outcome-${result.outcome.toLowerCase()}`}>
        {OUTCOME[result.outcome]}{result.payout > 0 && ` · ${formatChips(result.payout)}칩 지급`}</p>
    </div>
  </div>;
}

/** 베팅 자리. 누르면 이 자리를 베팅 대상으로 고른다. */
function BetZone({ side, payout, selected, stake, winner, disabled, onPick, stackRef }: {
  side: Side; payout: string; selected: boolean; stake: number; winner: boolean; disabled: boolean; onPick: () => void;
  stackRef: (el: HTMLElement | null) => void;
}) {
  const stack = selected ? chipStack(stake) : [];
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

function Hand({ title, side, cards, score, shown, winner }: {
  title: string; side: 'player' | 'banker'; cards: Card[]; score: number | null; shown: Set<string>; winner: boolean;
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
        return <div key={i} className={`card back${i === 2 && !card ? ' empty' : ''}`} aria-hidden="true" />;
      })}
    </div>
  </div>;
}

export function BaccaratTable() {
  const game = useBaccarat();
  const stacks = useRef<Partial<Record<Side, HTMLElement | null>>>({});
  const { table, bet, result, phase } = game;
  const shown = new Set(result ? revealOrder(result).slice(0, game.revealed).map((s) => `${s.side}-${s.index}`) : []);
  const finished = phase === 'done' && result;
  const status = STATUS[phase] ?? (finished ? '' : game.blocked ?? '게임을 시작할 수 있어요');
  const wins = (side: Side) => Boolean(finished && result.winner === side);
  const [banner, closeBanner] = useResultBanner(phase, result);

  return <section className="baccarat" aria-labelledby="baccarat-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">LIVE PLAY · 8-DECK SHOE</p>
        <div className="title-row"><h2 id="baccarat-title">바카라 (Baccarat)</h2><BaccaratHelp /></div>
      </div>
      <div className="balance">
        <span className="coin" aria-hidden="true">₩</span>
        <div><p className="label">CHIP BALANCE</p><p className="amount">{table ? formatChips(table.balance) : '—'} 칩</p></div>
        <button type="button" className="charge" onClick={() => void game.charge()}
          disabled={!game.editable || !table || table.balance >= TOP_UP_BELOW}
          aria-label="무료 충전" title="잔액이 100칩 미만일 때 충전할 수 있어요">+충전</button>
      </div>
    </div>

    <div className="bac-layout">
    <div className="felt bac-felt">
      <ResultRoad history={game.history} />
      <RaccoonDealer dealing={phase === 'revealing'} />
      <div className="spots" role="radiogroup" aria-label="베팅 대상">
        <Hand title="PLAYER" side="player" cards={result?.playerCards ?? []} shown={shown}
          score={result && shownScore(result.playerCards, 'player', shown)} winner={wins('PLAYER')} />
        <Hand title="BANKER" side="banker" cards={result?.bankerCards ?? []} shown={shown}
          score={result && shownScore(result.bankerCards, 'banker', shown)} winner={wins('BANKER')} />
        {SIDES.map(({ side, payout }) => <BetZone key={side} side={side} payout={payout} selected={bet.target === side}
          stake={bet.stake} winner={wins(side)} disabled={!game.editable} onPick={() => game.pick(side)}
          stackRef={(el) => { stacks.current[side] = el; }} />)}
      </div>
    </div>

    {banner && <ResultBanner result={banner} onClose={closeBanner} />}

    <div className="bac-controls">
    {finished && <p className={`outcome outcome-${result.outcome.toLowerCase()}`} role="status">
      {result.winner === 'TIE' ? '무승부' : `${SIDE_LABELS[result.winner]} 승리`} · {SIDE_LABELS[result.target]} {formatChips(result.stake)}칩 {OUTCOME[result.outcome]}
      {result.payout > 0 && <> · {formatChips(result.payout)}칩 지급</>}
    </p>}

    <p className="label bac-chips-label">CHIPS · <b className="stake">{formatChips(bet.stake)}칩</b> <span className="muted">
      {bet.target ? `${SIDE_LABELS[bet.target]}에 걸기 (100~10,000)` : '베팅할 곳을 먼저 골라 주세요'}</span></p>
    <div className="chip-rack bac-chip-rack">
      <ChipRack disabled={!game.editable || !bet.target} onAdd={game.add}
        target={() => (bet.target && stacks.current[bet.target]) || null} />
      <button type="button" className="ghost" disabled={!game.editable || bet.stake === 0} onClick={game.undo}>되돌리기</button>
      <button type="button" className="ghost" disabled={!game.editable || bet.stake === 0} onClick={game.reset}>초기화</button>
    </div>

    <div className="table-actions">
      {phase === 'uncertain'
        ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : <button type="button" className="primary" disabled={!game.editable || Boolean(game.blocked)} onClick={game.start}>
          {phase === 'starting' || phase === 'retrying' ? '진행 중…' : '게임 시작'}</button>}
      <span role="status" className="table-status">{game.message || status}</span>
    </div>
    </div>
    </div>

    <BaccaratVoice game={game} />

    {game.history.length > 0 && <div className="bead" aria-label="이번 접속의 승리 기록">
      <p className="label">BEAD PLATE ROADMAP</p>
      <div className="bead-row">{game.history.map((side, i) => <span key={i} className={`bead-dot bead-${side.toLowerCase()}`}>{side[0]}</span>)}</div>
    </div>}
  </section>;
}
