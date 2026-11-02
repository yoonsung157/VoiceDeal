import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import { formatChips } from '../../shared/cards';
import { SicBoHelp } from './SicBoHelp';
import { SicBoVoice } from './SicBoVoice';
import { CHIPS, betTotal, spotInfo, winningSpots } from './spots';
import type { Spot } from './spots';
import { useSicBo } from './useSicBo';
import type { SicBoPhase } from './useSicBo';

const TOP_UP_BELOW = 100;
const IDLE_DICE = [1, 3, 5];
const STATUS: Partial<Record<SicBoPhase, string>> = {
  loading: '다이사이 정보를 불러오는 중', rolling: '주사위가 구르는 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  offline: '서버에 연결할 수 없어요',
};
/** 눈마다 찍히는 점 위치(3×3 칸 번호 0~8). */
const PIPS: Record<number, number[]> = { 1: [4], 2: [0, 8], 3: [0, 4, 8], 4: [0, 2, 6, 8], 5: [0, 2, 4, 6, 8], 6: [0, 2, 3, 5, 6, 8] };
const FACES = [1, 2, 3, 4, 5, 6];
const PAIRS = FACES.flatMap((a) => FACES.filter((b) => b > a).map((b) => `PAIR_${a}${b}`));

function Die({ face, rolling = false, small = false }: { face: number; rolling?: boolean; small?: boolean }) {
  return <span className={`sicbo-die${rolling ? ' rolling' : ''}${small ? ' small' : ''}`} role="img" aria-label={`주사위 ${face}`}>
    {Array.from({ length: 9 }, (_, i) => <i key={i} className={PIPS[face].includes(i) ? 'pip' : ''} />)}
  </span>;
}

export function SicBoTable() {
  const game = useSicBo();
  const { table, result, phase, bets } = game;
  const rolling = phase === 'rolling' || phase === 'retrying';
  const wins = result ? winningSpots(result.dice) : new Set<Spot>();
  const status = STATUS[phase] ?? (result ? '' : game.blocked ?? '굴릴 수 있어요');
  const total = betTotal(bets);

  // 구르는 동안 눈을 빠르게 바꿔 보여 준다(결과와 무관한 연출).
  const [tumble, setTumble] = useState(IDLE_DICE);
  useEffect(() => {
    if (!rolling) return;
    const id = window.setInterval(() => setTumble(() => [0, 0, 0].map(() => 1 + Math.floor(Math.random() * 6))), 90);
    return () => clearInterval(id);
  }, [rolling]);
  const dice = rolling ? tumble : result ? result.dice : IDLE_DICE;

  const cell = (spot: Spot, extra = '', content?: ReactNode) => {
    const info = spotInfo(spot);
    const stake = bets[spot];
    const betResult = result?.bets.find((b) => b.spot === spot);
    return <button key={spot} type="button" className={`sicbo-spot ${extra}${wins.has(spot) ? ' win' : ''}${stake ? ' has-bet' : ''}`}
      disabled={!game.editable} onClick={() => game.place(spot)}
      aria-label={`${info.label} ${info.odds}${stake ? `, ${formatChips(stake)}칩` : ''}${wins.has(spot) && result ? ', 당첨' : ''}`}>
      {content ?? <span className="spot-label">{info.label}</span>}
      <span className="spot-odds">{info.odds}</span>
      {stake ? <span className={`spot-chip${betResult?.outcome === 'WIN' ? ' paid' : ''}`}>{formatChips(stake)}</span> : null}
    </button>;
  };

  return <section className="sicbo" aria-labelledby="sicbo-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">3 DICE · 52 SPOTS · MACAU TABLE</p>
        <div className="title-row"><h2 id="sicbo-title">다이사이 (Sic Bo)</h2><SicBoHelp /></div>
      </div>
      <div className="balance">
        <span className="coin" aria-hidden="true">₩</span>
        <div><p className="label">CHIP BALANCE</p><p className="amount">{table ? formatChips(table.balance) : '—'} 칩</p></div>
        <button type="button" className="charge" onClick={() => void game.charge()}
          disabled={!game.editable || !table || table.balance >= TOP_UP_BELOW}
          aria-label="무료 충전" title="잔액이 100칩 미만일 때 충전할 수 있어요">+충전</button>
      </div>
    </div>

    <div className="sicbo-shaker" aria-label="주사위" aria-busy={rolling}>
      {dice.map((face, i) => <Die key={i} face={face} rolling={rolling} />)}
      {result && !rolling && <p className="sicbo-total">합계 <b>{result.total}</b>{result.triple ? ' · 트리플' : ` · ${result.total <= 10 ? '소' : '대'} · ${result.total % 2 ? '홀' : '짝'}`}</p>}
    </div>

    {result && !rolling && <div className={`outcome outcome-${result.totalPayout > 0 ? 'win' : 'lose'}`} role="status">
      <p>{formatChips(result.totalStake)}칩 베팅 · {result.totalPayout > 0 ? <>{formatChips(result.totalPayout)}칩 지급</> : '모두 짐'}</p>
      <ul className="sicbo-wins">
        {result.bets.filter((b) => b.outcome === 'WIN').map((b) => <li key={b.spot}>{spotInfo(b.spot).label} · {formatChips(b.stake)} → {formatChips(b.payout)}칩</li>)}
      </ul>
    </div>}

    <div className="sicbo-board">
      <div className="sicbo-row sicbo-main">
        {cell('SMALL', 'wide')}{cell('ODD')}{cell('ANY_TRIPLE', 'triple-any')}{cell('EVEN')}{cell('BIG', 'wide')}
      </div>
      <p className="sicbo-group">특정 더블 10:1 · 특정 트리플 180:1</p>
      <div className="sicbo-row sicbo-six">
        {FACES.map((n) => cell(`DOUBLE_${n}`, 'dice-spot', <span className="spot-dice"><Die face={n} small /><Die face={n} small /></span>))}
      </div>
      <div className="sicbo-row sicbo-six">
        {FACES.map((n) => cell(`TRIPLE_${n}`, 'dice-spot', <span className="spot-dice"><Die face={n} small /><Die face={n} small /><Die face={n} small /></span>))}
      </div>
      <p className="sicbo-group">합계</p>
      <div className="sicbo-row sicbo-totals">{Array.from({ length: 14 }, (_, i) => cell(`TOTAL_${i + 4}`, 'total', <span className="spot-label">{i + 4}</span>))}</div>
      <p className="sicbo-group">두 숫자 조합 5:1</p>
      <div className="sicbo-row sicbo-pairs">
        {PAIRS.map((spot) => cell(spot, 'dice-spot', <span className="spot-dice"><Die face={Number(spot[5])} small /><Die face={Number(spot[6])} small /></span>))}
      </div>
      <p className="sicbo-group">단일 숫자 · 1개 1:1 · 2개 2:1 · 3개 3:1</p>
      <div className="sicbo-row sicbo-six">
        {FACES.map((n) => cell(`SINGLE_${n}`, 'dice-spot', <span className="spot-dice"><Die face={n} small /></span>))}
      </div>
    </div>

    <p className="label">CHIP · 자리를 누를 때마다 올라가요 · 합계 <b className="stake">{formatChips(total)}칩</b> <span className="muted">/ 10,000</span></p>
    <div className="slot-stake">
      {CHIPS.map((amount) => <button key={amount} type="button" className={`stake-pill${game.chip === amount ? ' selected' : ''}`}
        aria-pressed={game.chip === amount} disabled={!game.editable} onClick={() => game.setChip(amount)}>{formatChips(amount)}</button>)}
      <button type="button" className="ghost" disabled={!game.editable || total === 0} onClick={game.clear}>지우기</button>
    </div>

    <div className="table-actions">
      {phase === 'uncertain'
        ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : <button type="button" className="primary slot-spin" disabled={!game.editable || Boolean(game.blocked)} onClick={game.start}>
          {rolling ? '구르는 중…' : result ? '같은 베팅으로 굴리기' : 'ROLL'}</button>}
      <span role="status" className="table-status">{game.message || status}</span>
    </div>

    <SicBoVoice game={game} />
  </section>;
}
