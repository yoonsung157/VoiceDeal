import { useRef } from 'react';
import type { CSSProperties } from 'react';
import type { Card } from '../../shared/api/client';
import { cardFace, formatChips } from '../../shared/cards';
import { Chip, ChipRack } from '../baccarat/ChipRack';
import { chipStack } from '../baccarat/chips';
import type { BetResult, Spot } from './api';
import { ACTION_LABELS, ACTION_MULTIPLE, CATEGORY_LABELS } from './rules';
import type { Action } from './rules';
import { FLIP_MS, useUltimateHoldem } from './useUltimateHoldem';
import type { ChipSpot, TablePhase } from './useUltimateHoldem';
import { UltimateHoldemHelp } from './UltimateHoldemHelp';
import { UltimateHoldemVoice } from './UltimateHoldemVoice';

const TOP_UP_BELOW = 100;
const STATUS: Partial<Record<TablePhase, string>> = {
  loading: '테이블 정보를 불러오는 중', sending: '처리 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  offline: '서버에 연결할 수 없어요',
};
const PHASE_HINT = { PREFLOP: '내 카드 2장을 보고 4배·3배 플레이하거나 체크하세요', FLOP: '플롭 3장을 보고 2배 플레이하거나 체크하세요',
  RIVER: '보드 5장을 보고 1배 플레이하거나 폴드하세요' } as const;
const SPOT_LABELS: Record<Spot, string> = { ANTE: '앤티', BLIND: '블라인드', PLAY: '플레이', TRIPS: '트립스' };
const OUTCOME_TEXT = { WIN: '승', PUSH: '원금', LOSE: '짐' } as const;

/** 카드 한 장. 뒤집는 순서(order)가 있으면 뒷면에서 앞면으로 뒤집히며 나온다. */
function PlayingCard({ card, order }: { card: Card | undefined; order: number }) {
  if (!card) return <div className="card back" aria-label="뒤집힌 카드" />;
  const face = cardFace(card);
  const front = <div className={`card face${face.red ? ' red' : ''}`} aria-label={face.label}><span>{face.rank}</span><span>{face.suit}</span></div>;
  if (order < 0) return front;
  return <div className="card card-flip"><div className="card-flip-inner" style={{ animationDelay: `${order * FLIP_MS}ms` } as CSSProperties}>
    {front}<div className="card back" aria-hidden="true" /></div></div>;
}

export function UltimateHoldemTable() {
  const game = useUltimateHoldem();
  const stacks = useRef<Partial<Record<Spot, HTMLElement | null>>>({});
  const { table, round, phase } = game;
  const settled = round?.phase === 'SETTLED' && !game.revealing;
  const order = (key: string) => game.flipping.indexOf(key);
  const status = STATUS[phase] ?? (game.revealing ? '카드를 여는 중'
    : round && round.phase !== 'SETTLED' ? PHASE_HINT[round.phase] : game.blocked ?? '카드를 받을 수 있어요');
  const result = (spot: Spot): BetResult | undefined => settled ? round.bets?.find((b) => b.spot === spot) : undefined;
  // 판 중에는 걸린 금액을, 판 밖에서는 고른 금액(블라인드 = 앤티)을 보여 준다.
  const stakes: Record<Spot, number> = round && round.phase !== 'SETTLED'
    ? { ANTE: round.ante, BLIND: round.ante, PLAY: 0, TRIPS: round.trips }
    : settled || game.revealing ? { ANTE: round!.ante, BLIND: round!.ante, PLAY: round!.play, TRIPS: round!.trips }
      : { ANTE: game.ante, BLIND: game.ante, PLAY: 0, TRIPS: game.trips };
  const won = settled && round.winner === 1;

  const zone = (spot: Spot) => {
    const stake = stakes[spot];
    const pickable = (spot === 'ANTE' || spot === 'TRIPS') && game.canBet;
    const selected = game.canBet && game.target === spot;
    const res = result(spot);
    const stack = stake ? chipStack(stake) : [];
    return <button key={spot} type="button" role="radio" aria-checked={selected} disabled={!pickable}
      className={`uth-zone uth-${spot.toLowerCase()}${selected ? ' selected' : ''}${res ? ` ${res.outcome.toLowerCase()}` : ''}`}
      onClick={() => game.pick(spot as ChipSpot)}
      aria-label={`${SPOT_LABELS[spot]}${stake ? ` ${formatChips(stake)}칩` : ''}${res ? `, ${OUTCOME_TEXT[res.outcome]} ${formatChips(res.payout)}칩` : ''}`}>
      <span className="uth-zone-name">{SPOT_LABELS[spot]}</span>
      <span className="chip-stack" ref={(el) => { stacks.current[spot] = el; }}>
        {stack.map((value, i) => <Chip key={i === stack.length - 1 ? `top-${stake}` : i} value={value} mini />)}
      </span>
      {stake > 0 && <span className="zone-stake">{formatChips(stake)}</span>}
      {res && <span className="uth-zone-result">{OUTCOME_TEXT[res.outcome]}{res.payout > 0 ? ` ${formatChips(res.payout)}` : ''}</span>}
    </button>;
  };

  const actionButton = (action: Action) => {
    const cost = round ? round.ante * ACTION_MULTIPLE[action] : 0;
    return <button key={action} type="button" className={action === 'CHECK' || action === 'FOLD' ? 'ghost' : 'primary'}
      disabled={!game.canAct || !round?.allowedActions.includes(action)} onClick={() => game.play(action)}>
      {ACTION_LABELS[action]}{cost > 0 && <small> {formatChips(cost)}</small>}
    </button>;
  };
  const phaseActions: Action[] = round?.phase === 'PREFLOP' ? ['PLAY_4X', 'PLAY_3X', 'CHECK']
    : round?.phase === 'FLOP' ? ['PLAY_2X', 'CHECK'] : round?.phase === 'RIVER' ? ['PLAY_1X', 'FOLD'] : [];

  return <section className="ultimate-holdem" aria-labelledby="uth-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">ULTIMATE TEXAS HOLD'EM · VS DEALER · TRIPS</p>
        <div className="title-row"><h2 id="uth-title">얼티밋 홀덤 (Ultimate Hold'em)</h2><UltimateHoldemHelp /></div>
      </div>
      <button type="button" className="charge" onClick={() => void game.charge()}
        disabled={!game.canBet || !table || table.balance >= TOP_UP_BELOW}
        aria-label="무료 충전" title="잔액이 100칩 미만이고 진행 중인 판이 없을 때 충전할 수 있어요">+충전</button>
    </div>

    <div className="uth-layout">
      <div className="felt uth-felt">
        <div className="uth-row">
          <p className="uth-row-title">DEALER{settled && round.dealerHand && <b> · {CATEGORY_LABELS[round.dealerHand]}{round.dealerQualifies ? '' : ' (자격 없음)'}</b>}</p>
          <div className="hand-cards">
            {[0, 1].map((i) => <PlayingCard key={`${round?.roundId}-d${i}`} card={round?.dealerCards[i]} order={order(`dealer-${i}`)} />)}
          </div>
        </div>
        <div className="uth-row">
          <p className="uth-row-title">BOARD</p>
          <div className="hand-cards uth-board">
            {[0, 1, 2, 3, 4].map((i) => <PlayingCard key={`${round?.roundId}-b${i}`} card={round?.board[i]} order={order(`board-${i}`)} />)}
          </div>
        </div>
        <div className={`uth-row uth-player${won ? ' won' : ''}`}>
          <p className="uth-row-title">PLAYER{round?.playerHand && !game.revealing && <b> · {CATEGORY_LABELS[round.playerHand]}</b>}</p>
          <div className="hand-cards">
            {round ? round.playerCards.map((card, i) => <PlayingCard key={`${round.roundId}-p${i}`} card={card} order={order(`player-${i}`)} />)
              : [0, 1].map((i) => <div key={i} className="card back empty" aria-hidden="true" />)}
          </div>
        </div>
        <div className="uth-zones" role="radiogroup" aria-label="베팅 자리">
          {zone('ANTE')}{zone('BLIND')}{zone('PLAY')}{zone('TRIPS')}
        </div>
      </div>

      <div className="uth-controls">
        {settled && round && round.totalPayout !== null && <p className={`outcome outcome-${round.totalPayout > round.totalStake ? 'win' : round.totalPayout > 0 ? 'push' : 'lose'}`} role="status">
          {round.folded ? '폴드' : round.winner === 1 ? '플레이어 승' : round.winner === 0 ? '무승부' : '딜러 승'}
          {' · '}{formatChips(round.totalStake)}칩 베팅 · {round.totalPayout > 0 ? `${formatChips(round.totalPayout)}칩 지급` : '모두 잃음'}
        </p>}

        {game.inRound && <div className="uth-actions" role="group" aria-label="행동">{phaseActions.map(actionButton)}</div>}

        {!game.inRound && <>
          <p className="label uth-chips-label">CHIPS · 앤티 <b className="stake">{formatChips(game.ante)}</b> + 블라인드 {formatChips(game.ante)}
            {game.trips > 0 && <> + 트립스 {formatChips(game.trips)}</>} <span className="muted">
              {game.target === 'ANTE' ? '앤티에 올리기 (100~1,500)' : '트립스에 올리기 (0~1,000, 선택)'}</span></p>
          <div className="chip-rack uth-chip-rack">
            <ChipRack disabled={!game.canBet} onAdd={game.add} target={() => stacks.current[game.target] ?? null} />
            <button type="button" className="ghost" disabled={!game.canBet || game.ante + game.trips === 0} onClick={game.undo}>되돌리기</button>
            <button type="button" className="ghost" disabled={!game.canBet || game.ante + game.trips === 0} onClick={game.reset}>초기화</button>
          </div>
        </>}

        <div className="table-actions">
          {phase === 'uncertain' ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
            : phase === 'offline' ? <button type="button" className="primary" onClick={game.reload}>다시 연결</button>
              : !game.inRound && <button type="button" className="primary" disabled={!game.canBet || Boolean(game.blocked)} onClick={game.deal}>
                {phase === 'sending' || phase === 'retrying' ? '받는 중…' : round ? '새 판 받기' : '카드 받기'}</button>}
          <span role="status" className="table-status">{game.message || status}</span>
        </div>
      </div>
    </div>

    <UltimateHoldemVoice game={game} />
  </section>;
}
