import { useEffect, useRef, useState } from 'react';
import type { Card } from '../../shared/api/client';
import { cardFace, formatChips } from '../../shared/cards';
import { RaccoonDealer } from '../../shared/ui/RaccoonDealer';
import type { Action, Hand, HandOutcome, RoundView } from './api';
import { BlackjackVoice } from './BlackjackVoice';
import { cardsTotal } from './dealer';
import { resultTone } from './result';
import type { ResultTone } from './result';
import { actionCost } from './flow';
import { useBlackjack } from './useBlackjack';
import type { TablePhase } from './useBlackjack';
import { BlackjackHelp } from './BlackjackHelp';
import { useGrowSound, useKeySound } from '../../shared/sound/useSound';
import { playSound } from '../../shared/sound/engine';
import { chipLevel } from '../../shared/sound/recipes';
import { useRevealSpeed } from '../../shared/revealSpeed';

const CHIPS = [100, 1000, 5000, 10_000, 50_000, 100_000];
const PLAY_ACTIONS: { action: Action; label: string }[] = [
  { action: 'HIT', label: '히트' }, { action: 'STAND', label: '스탠드' },
  { action: 'DOUBLE', label: '더블' }, { action: 'SPLIT', label: '스플릿' },
];
const STATUS: Partial<Record<TablePhase, string>> = {
  loading: '테이블 정보를 불러오는 중', sending: '처리 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  offline: '서버에 연결할 수 없어요',
};
const OUTCOME: Record<HandOutcome, string> = { BLACKJACK: '블랙잭 승', WIN: '승', LOSE: '패', PUSH: '푸시 · 원금 반환' };

/** flip 번째 카드는 뒷면에서 앞면으로 뒤집히며 나타난다(딜러 홀 카드). 나머지는 평소처럼 놓인다. */
function Cards({ cards, hidden = 0, label, flip = -1 }: { cards: Card[]; hidden?: number; label: string; flip?: number }) {
  return <div className="hand-cards" aria-label={label}>
    {cards.map((card, i) => {
      const face = cardFace(card);
      const front = <div key={i} className={`card face${face.red ? ' red' : ''}`} aria-label={face.label}><span>{face.rank}</span><span>{face.suit}</span></div>;
      return i === flip
        ? <div key={i} className="card card-flip"><div className="card-flip-inner">{front}<div className="card back" aria-hidden="true" /></div></div>
        : front;
    })}
    {Array.from({ length: hidden }, (_, i) => <div key={`h${i}`} className="card back" aria-label="숨은 카드" />)}
  </div>;
}

const handTotal = (hand: Hand) => hand.blackjack ? '블랙잭' : hand.bust ? `${hand.total} 버스트` : `${hand.soft ? '소프트 ' : ''}${hand.total}`;

// 딜러 카드를 공개하는 동안에는 결과를 숨긴다(outcome을 null로 넘김).
function PlayerHand({ hand, index, count, active, outcome }: {
  hand: Hand; index: number; count: number; active: boolean; outcome: HandOutcome | null;
}) {
  const title = count > 1 ? `HAND ${index + 1}` : 'PLAYER';
  return <div className={`hand hand-player bj-hand${active ? ' active' : ''}${outcome ? ` bj-${outcome.toLowerCase()}` : ''}`}>
    <p className="hand-title">{title} <b>· {handTotal(hand)}</b>{active && <span className="turn-tag">차례</span>}</p>
    <Cards cards={hand.cards} label={`${title} 카드`} />
    <p className="bj-stake">{formatChips(hand.stake * (hand.doubled ? 2 : 1))}칩{hand.doubled && ' · 더블'}</p>
    {outcome && <p className="bj-result">{OUTCOME[outcome]}{hand.payout ? ` · ${formatChips(hand.payout)}칩 지급` : ''}</p>}
  </div>;
}

function Settlement({ round }: { round: RoundView }) {
  const stake = round.totalStake ?? 0;
  const payout = round.totalPayout ?? 0;
  const net = payout - stake;
  const tone = net > 0 ? 'win' : net < 0 ? 'lose' : 'push';
  return <p className={`outcome outcome-${tone}`} role="status">
    딜러 {round.dealerTotal > 21 ? `${round.dealerTotal} 버스트` : round.dealerTotal} · 건 칩 {formatChips(stake)} · 받은 칩 {formatChips(payout)}
    {' '}({net > 0 ? '+' : ''}{formatChips(net)})
    {round.insuranceStake > 0 && <> · 보험 {formatChips(round.insuranceStake)}칩 포함</>}
  </p>;
}

// 가운데 결과를 띄우는 시간. styles.css의 .result-banner 사라지는 애니메이션(2.2초 + 0.3초)과 맞춘다.
const RESULT_SHOW_MS = 2500;
const BANNER: Record<ResultTone, { side: string; title: string; korean: string }> = {
  win: { side: 'player', title: 'YOU WIN', korean: '승리' },
  lose: { side: 'banker', title: 'DEALER WIN', korean: '패배' },
  push: { side: 'tie', title: 'PUSH', korean: '무승부 · 원금 반환' },
};

/** 딜러 카드 공개가 끝난 판의 결과를 화면 가운데 크게 잠시 띄운다. 새로고침으로 되찾은 판이나 다음 판이 시작되면 띄우지 않는다. */
function useResultBanner(dealing: boolean, round: RoundView | null) {
  const [banner, setBanner] = useState<RoundView | null>(null);
  const previous = useRef(dealing);
  useEffect(() => {
    const was = previous.current;
    previous.current = dealing;
    if (dealing || round?.phase !== 'SETTLED') { setBanner(null); return; }
    if (!was) return;
    setBanner(round);
    const timer = window.setTimeout(() => setBanner(null), RESULT_SHOW_MS);
    return () => window.clearTimeout(timer);
  }, [dealing, round]);
  return [banner, () => setBanner(null)] as const;
}

/** 화면 가운데 결과. 아래쪽 정산 문구가 같은 내용을 읽어 주므로 화면 낭독기에는 숨긴다. 누르면 바로 닫힌다. */
function ResultBanner({ round, onClose }: { round: RoundView; onClose: () => void }) {
  const tone = resultTone(round);
  const blackjack = tone === 'win' && round.hands.some((hand) => hand.outcome === 'BLACKJACK');
  const { side, title, korean } = BANNER[tone];
  const stake = round.totalStake ?? 0;
  const payout = round.totalPayout ?? 0;
  const net = payout - stake;
  const dealer = round.dealerTotal > 21 ? `${round.dealerTotal} 버스트` : round.dealerTotal;
  return <div className="result-banner-layer" aria-hidden="true">
    <div className={`result-banner result-${side}`} onClick={onClose}>
      <p className="result-winner">{blackjack ? 'BLACKJACK' : title}</p>
      <p className="result-korean">{blackjack ? '블랙잭 승리' : korean}</p>
      <p className="result-score"><span className="score-player">P {round.hands.map((hand) => hand.total).join(' · ')}</span>
        {' : '}<span className="score-banker">{dealer} D</span></p>
      <p className={`result-mine outcome-${tone}`}>{net > 0 ? '+' : ''}{formatChips(net)}칩{payout > 0 && ` · ${formatChips(payout)}칩 지급`}</p>
    </div>
  </div>;
}

export function BlackjackTable() {
  const revealSpeed = useRevealSpeed();
  const game = useBlackjack();
  const { table, round, phase } = game;
  const allowed = (action: Action) => Boolean(round?.allowedActions.includes(action)) && !game.busy;
  const status = STATUS[phase] ?? (game.dealing ? '딜러가 카드를 뽑는 중' : game.inRound ? '행동을 골라 주세요' : game.blocked ?? '카드를 받을 수 있어요');
  // 딜러 카드는 공개된 장수만큼만 보이고, 아직 안 뒤집은 홀 카드는 뒷면으로 둔다.
  const dealerCards = round?.dealerCards.slice(0, game.dealerShown) ?? [];
  const dealerTotal = round && (game.dealing ? cardsTotal(dealerCards) : round.dealerTotal);
  const settled = round?.phase === 'SETTLED' && !game.dealing;
  const [banner, closeBanner] = useResultBanner(game.dealing, round);
  // 소리: 보이는 카드가 늘 때마다 한 장씩, 홀 카드를 뒤집을 때, 버스트, 결과(블랙잭·짐 — 이김은 상단 잔액이 오를 때 난다).
  const shownCards = round ? round.hands.reduce((sum, hand) => sum + hand.cards.length, 0) + game.dealerShown : 0;
  useGrowSound(shownCards, 'cardDeal', round?.roundId);
  useKeySound(round && !round.holeHidden && game.dealerShown > 1 ? round.roundId : null, 'cardHeavy');
  useKeySound(round?.hands.some((hand) => hand.bust) ? `${round.roundId}-${round.hands.filter((h) => h.bust).length}` : null, 'bust');
  const blackjackWin = round?.hands.some((hand) => hand.outcome === 'BLACKJACK');
  useKeySound(settled && round ? round.roundId : null, blackjackWin ? 'special' : round?.totalPayout === 0 ? 'lose' : null);

  return <section className="blackjack" aria-labelledby="blackjack-title" data-reveal={revealSpeed}>
    <div className="table-hud">
      <div>
        <p className="eyebrow">LIVE PLAY · 6-DECK · DEALER HITS SOFT 17</p>
        <div className="title-row"><h1 id="blackjack-title">블랙잭 (Blackjack)</h1><BlackjackHelp /></div>
      </div>
    </div>

    <div className="bj-layout">
    <div className="felt bj-table">
      <RaccoonDealer dealing={game.dealing} />
      <div className="hand hand-banker bj-dealer">
        <p className="hand-title">DEALER{round && <b> · {round.holeHidden || dealerCards.length < 2 ? `보이는 카드 ${dealerTotal}` : dealerTotal}</b>}</p>
        {round ? <Cards cards={dealerCards} hidden={round.holeHidden || dealerCards.length < 2 ? 1 : 0} label="딜러 카드" flip={1} />
          : <div className="hand-cards"><div className="card back empty" aria-hidden="true" /><div className="card back empty" aria-hidden="true" /></div>}
      </div>
      <div className="hands">
        {round ? round.hands.map((hand, i) => <PlayerHand key={i} hand={hand} index={i} count={round.hands.length}
          active={round.phase === 'PLAYER_TURN' && round.activeHand === i} outcome={game.dealing ? null : hand.outcome} />)
          : <div className="hand hand-player"><p className="hand-title">PLAYER</p>
            <div className="hand-cards"><div className="card back empty" aria-hidden="true" /><div className="card back empty" aria-hidden="true" /></div></div>}
      </div>
    </div>

    {banner && <ResultBanner round={banner} onClose={closeBanner} />}

    <div className="bj-controls">
    {settled && round && <Settlement round={round} />}

    {round?.phase === 'INSURANCE' && <div className="bj-insurance" role="group" aria-label="보험">
      <p>딜러 업카드가 A예요. 보험을 들면 {formatChips(actionCost(round, 'INSURE'))}칩이 빠지고, 딜러가 블랙잭이면 2:1로 받아요.</p>
      <div className="chips">
        <button type="button" disabled={!allowed('INSURE')} onClick={() => game.play('INSURE')}>보험 들기 (+{formatChips(actionCost(round, 'INSURE'))})</button>
        <button type="button" className="ghost" disabled={!allowed('DECLINE_INSURANCE')} onClick={() => game.play('DECLINE_INSURANCE')}>보험 안 들기</button>
      </div>
    </div>}

    {round?.phase === 'PLAYER_TURN' && <div className="bj-actions" role="group" aria-label="행동">
      {PLAY_ACTIONS.map(({ action, label }) => {
        const cost = actionCost(round, action);
        return <button key={action} type="button" className={action === 'STAND' ? 'ghost' : undefined}
          disabled={!allowed(action)} onClick={() => game.play(action)}>
          {label}{cost > 0 && <small> +{formatChips(cost)}</small>}
        </button>;
      })}
    </div>}

    {!game.inRound && <>
      <p className="label bj-bet-label">BET AMOUNT · <b className="stake">{formatChips(game.stake)}칩</b> <span className="muted">(100칩 이상 · 블랙잭 3:2)</span></p>
      <div className="chips bj-bet-chips">
        {CHIPS.map((amount) => <button key={amount} type="button" disabled={!game.canBet} onClick={() => { game.add(amount); playSound('chip', chipLevel(amount)); }}>+{formatChips(amount)}</button>)}
        <button type="button" className="ghost" disabled={!game.canBet} onClick={game.reset}>초기화</button>
      </div>
    </>}

    <div className="table-actions">
      {phase === 'uncertain' ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : phase === 'offline' ? <button type="button" className="primary" onClick={game.reload}>다시 연결</button>
          : !game.inRound && <button type="button" className="primary" disabled={!game.canBet || Boolean(game.blocked)} onClick={game.start}>
            {phase === 'sending' || phase === 'retrying' ? '진행 중…' : round ? '새 판 시작' : '카드 받기'}</button>}
      <span role="status" className="table-status">{game.message || status}</span>
    </div>
    </div>
    </div>

    <BlackjackVoice game={game} />
  </section>;
}
