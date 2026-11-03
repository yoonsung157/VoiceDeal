import { useRef } from 'react';
import type { Card } from '../../shared/api/client';
import { cardFace, formatChips } from '../../shared/cards';
import { bigRoad, ROAD_COLUMNS, ROAD_ROWS } from '../baccarat/road';
import type { Side } from '../baccarat/api';
import { Chip, ChipRack } from '../baccarat/ChipRack';
import { chipStack } from '../baccarat/chips';
import { DragonTigerHelp } from './DragonTigerHelp';
import { DragonTigerVoice } from './DragonTigerVoice';
import { SPOT_INFO, WINNER_LABELS, betTotal } from './spots';
import type { Spot, Winner } from './spots';
import { useDragonTiger } from './useDragonTiger';
import type { DragonTigerPhase } from './useDragonTiger';

const TOP_UP_BELOW = 100;
const STATUS: Partial<Record<DragonTigerPhase, string>> = {
  loading: '드래곤 타이거 정보를 불러오는 중', dealing: '카드를 나누는 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  revealing: '카드를 공개하는 중', offline: '서버에 연결할 수 없어요',
};
// 기록판은 바카라 빅로드를 그대로 쓴다. 드래곤은 빨강(뱅커 칸), 타이거는 파랑(플레이어 칸)으로 그린다.
const ROAD_SIDE: Record<Winner, Side> = { DRAGON: 'BANKER', TIGER: 'PLAYER', TIE: 'TIE' };
const OUTCOME_TEXT = { WIN: '당첨', HALF: '절반 반환', LOSE: '짐' } as const;

/** 뒤집기 전에는 너구리 뒷면, 공개되면 블랙잭 홀 카드와 같은 3D 뒤집기로 앞면이 나온다. */
function DealtCard({ card, shown }: { card: Card | null; shown: boolean }) {
  if (!card || !shown) return <div className="card back" aria-label="뒤집힌 카드" />;
  const face = cardFace(card);
  return <div className="card card-flip"><div className="card-flip-inner">
    <div className={`card face${face.red ? ' red' : ''}`} aria-label={face.label}><span>{face.rank}</span><span>{face.suit}</span></div>
    <div className="card back" aria-hidden="true" />
  </div></div>;
}

/** 이번 접속의 결과 기록(바카라식 빅로드). 타이는 앞 칸에 횟수로 적는다. */
function ResultRoad({ history }: { history: Winner[] }) {
  const filled = bigRoad(history.map((w) => ROAD_SIDE[w])).slice(-ROAD_COLUMNS);
  const columns = Array.from({ length: ROAD_COLUMNS }, (_, c) =>
    Array.from({ length: ROAD_ROWS }, (_, r) => filled[c]?.[r] ?? null));
  return <div className="road dt-road" role="img" aria-label={history.length
    ? `결과 기록 ${history.length}판: ${history.map((w) => WINNER_LABELS[w]).join(', ')}` : '결과 기록 없음'}>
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

export function DragonTigerTable() {
  const game = useDragonTiger();
  const stacks = useRef<Partial<Record<Spot, HTMLElement | null>>>({});
  const { table, result, phase, bets, revealed } = game;
  const done = phase === 'done' && result;
  const busy = ['dealing', 'retrying', 'revealing'].includes(phase);
  const status = STATUS[phase] ?? (done ? '' : game.blocked ?? '시작할 수 있어요');
  const total = betTotal(bets);
  // 이번 판에 이긴 자리(건 칩이 없어도 강조한다). 같은 무늬 타이면 타이도 함께 이긴다.
  const winsSpot = (spot: Spot) => Boolean(done && (spot === result.winner || (spot === 'SUITED_TIE' && result.suitedTie)));

  const spot = (key: Spot) => {
    const info = SPOT_INFO[key];
    const stake = bets[key];
    const betResult = done ? result.bets.find((b) => b.spot === key) : undefined;
    const selected = game.target === key;
    const stack = stake ? chipStack(stake) : [];
    // 바카라 베팅 자리와 같다: 누르면 칩을 올릴 자리로 고르고, 칩 더미와 금액은 글자 위에 겹쳐 띄운다.
    return <button key={key} type="button" role="radio" aria-checked={selected}
      className={`dt-spot dt-${key.toLowerCase().replace('_', '-')}${selected ? ' selected' : ''}${winsSpot(key) ? ' win' : ''}${stake ? ' has-bet' : ''}`}
      disabled={!game.editable} onClick={() => game.pick(key)}
      aria-label={`${info.label} ${info.odds}${stake ? `, ${formatChips(stake)}칩` : ''}${betResult ? `, ${OUTCOME_TEXT[betResult.outcome]}` : ''}`}>
      <span className="spot-label">{info.label}</span>
      <span className="spot-odds">{info.odds}</span>
      <span className="chip-stack" ref={(el) => { stacks.current[key] = el; }}>
        {stack.map((value, i) => <Chip key={i === stack.length - 1 ? `top-${stake}` : i} value={value} mini />)}
      </span>
      {stake ? <span className={`zone-stake${betResult && betResult.payout > 0 ? ' paid' : ''}`}>{formatChips(stake)}</span> : null}
    </button>;
  };

  const hand = (side: 'DRAGON' | 'TIGER') => {
    const card = result ? (side === 'DRAGON' ? result.dragonCard : result.tigerCard) : null;
    const shown = Boolean(result) && revealed >= (side === 'DRAGON' ? 1 : 2);
    const rank = result && shown ? (side === 'DRAGON' ? result.dragonRank : result.tigerRank) : null;
    const won = done && (result.winner === side);
    return <div className={`dt-hand dt-hand-${side.toLowerCase()}${won ? ' won' : ''}`}>
      <p className="dt-hand-title">{side === 'DRAGON' ? '🐉 DRAGON' : '🐯 TIGER'}</p>
      <DealtCard card={card} shown={shown} />
      {/* 서열은 카드 아래 늘 같은 자리에 둔다. 제목에 붙이면 카드가 열릴 때 칸이 넓어져 옆 칸을 밀어낸다. */}
      <b className="dt-rank" aria-label={rank !== null ? `서열 ${rank}` : undefined}>{rank ?? ' '}</b>
      {won && <span className="win-tag">승</span>}
    </div>;
  };

  return <section className="dragon-tiger" aria-labelledby="dt-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">8-DECK · ONE CARD EACH · A LOW K HIGH</p>
        <div className="title-row"><h2 id="dt-title">드래곤 타이거 (Dragon Tiger)</h2><DragonTigerHelp /></div>
      </div>
      <button type="button" className="charge" onClick={() => void game.charge()}
        disabled={!game.editable || !table || table.balance >= TOP_UP_BELOW}
        aria-label="무료 충전" title="잔액이 100칩 미만일 때 충전할 수 있어요">+충전</button>
    </div>

    <div className="dt-felt">
      <div className="dt-cards" aria-busy={busy}>
        {hand('DRAGON')}
        <span className="dt-vs" aria-hidden="true">VS</span>
        {hand('TIGER')}
      </div>
      <ResultRoad history={game.history} />
    </div>

    {done && <div className={`outcome outcome-${result.totalPayout > result.totalStake ? 'win' : result.totalPayout > 0 ? 'push' : 'lose'}`} role="status">
      <p>{WINNER_LABELS[result.winner]}{result.winner === 'TIE' && result.suitedTie ? ' (같은 무늬)' : ''} · {result.dragonRank} : {result.tigerRank}
        {' · '}{formatChips(result.totalStake)}칩 베팅 · {result.totalPayout > 0 ? <>{formatChips(result.totalPayout)}칩 지급</> : '모두 짐'}</p>
      <ul className="sicbo-wins">
        {result.bets.filter((b) => b.payout > 0).map((b) => <li key={b.spot}>{SPOT_INFO[b.spot].label} · {OUTCOME_TEXT[b.outcome]} · {formatChips(b.stake)} → {formatChips(b.payout)}칩</li>)}
      </ul>
    </div>}

    <div className="dt-board" role="radiogroup" aria-label="베팅 자리">
      {spot('DRAGON')}
      <div className="dt-ties">{spot('TIE')}{spot('SUITED_TIE')}</div>
      {spot('TIGER')}
    </div>

    <p className="label dt-chips-label">CHIPS · 합계 <b className="stake">{formatChips(total)}칩</b> <span className="muted">
      {game.target ? `${SPOT_INFO[game.target].label}에 올리기 (한 판 합계 10,000까지)` : '칩을 올릴 자리를 먼저 골라 주세요'}</span></p>
    <div className="chip-rack dt-chip-rack">
      <ChipRack disabled={!game.editable || !game.target} onAdd={game.add}
        target={() => (game.target && stacks.current[game.target]) || null} />
      <button type="button" className="ghost" disabled={!game.editable || total === 0} onClick={game.undo}>되돌리기</button>
      <button type="button" className="ghost" disabled={!game.editable || total === 0} onClick={game.clear}>초기화</button>
    </div>

    <div className="table-actions">
      {phase === 'uncertain'
        ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : <button type="button" className="primary slot-spin" disabled={!game.editable || Boolean(game.blocked)} onClick={game.start}>
          {busy ? '진행 중…' : result ? '같은 베팅으로 시작' : 'DEAL'}</button>}
      <span role="status" className="table-status">{game.message || status}</span>
    </div>

    <DragonTigerVoice game={game} />
  </section>;
}
