import { useEffect, useState } from 'react';
import type { CSSProperties } from 'react';
import { formatChips } from '../../shared/cards';
import { Chip } from '../baccarat/ChipRack';
import { CHIP_VALUES, chipLabel } from '../baccarat/chips';
import type { ChipValue } from '../baccarat/chips';
import type { Outcome } from './api';
import { BOARD, OUTSIDE_INFO, color, covers, spotName } from './board';
import type { OutsideSpot, Spot } from './board';
import { RouletteHelp } from './RouletteHelp';
import { RouletteVoice } from './RouletteVoice';
import { useRoulette } from './useRoulette';
import type { RoulettePhase } from './useRoulette';
import { RouletteWheelView } from './RouletteWheelView';

const TOP_UP_BELOW = 100;
// 좁은 화면에서 휠을 판 위에 띄운 채 결과를 보여 주는 시간
const LIFT_HOLD_MS = 1400;
const STATUS: Partial<Record<RoulettePhase, string>> = {
  loading: '룰렛 정보를 불러오는 중', spinning: '결과를 받는 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  rolling: '휠이 돌아가는 중', offline: '서버에 연결할 수 없어요',
};
const OUTCOME: Record<Outcome, string> = { WIN: '당첨', PUSH: '본전', LOSE: '꽝' };
const COLOR_NAME = { RED: '빨강', BLACK: '검정', GREEN: '초록' } as const;

function SpotLabel({ spot }: { spot: Spot }) {
  if (!(spot in OUTSIDE_INFO)) return <>{spot}</>;
  const info = OUTSIDE_INFO[spot as OutsideSpot];
  if (spot === 'RED' || spot === 'BLACK') return <span className={`diamond diamond-${spot.toLowerCase()}`} aria-label={info.label} />;
  return <>{info.short}</>;
}

export function RouletteTable() {
  const game = useRoulette();
  const [chip, setChip] = useState<ChipValue>(100);

  const { table, result, phase, layout } = game;
  const finished = phase === 'done' && result;
  // 좁은 화면에서는 결과 상자가 위쪽에 있어, SPIN 옆 상태 줄에도 짧게 결과를 적는다.
  const status = STATUS[phase] ?? (finished
    ? `${result.number} ${COLOR_NAME[result.color]} · ${result.outcome === 'LOSE' && result.payout > 0 ? '손실' : OUTCOME[result.outcome]}${result.payout > 0 ? ` +${formatChips(result.payout)}` : ''}`
    : game.blocked ?? '돌릴 수 있어요');
  // 휠이 도는 동안과 멈춘 직후 잠깐 lifted. 좁은 화면 CSS만 이 값으로 휠을 판 위에 띄운다.
  const [lifted, setLifted] = useState(false);
  useEffect(() => {
    if (phase === 'rolling') { setLifted(true); return; }
    const timer = window.setTimeout(() => setLifted(false), LIFT_HOLD_MS);
    return () => window.clearTimeout(timer);
  }, [phase]);

  return <section className="roulette" aria-labelledby="roulette-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">EUROPEAN · SINGLE ZERO · 37 POCKETS</p>
        <div className="title-row"><h2 id="roulette-title">룰렛 (Roulette)</h2><RouletteHelp /></div>
      </div>
      <div className="balance">
        <span className="coin" aria-hidden="true">₩</span>
        <div><p className="label">CHIP BALANCE</p><p className="amount">{table ? formatChips(table.balance) : '—'} 칩</p></div>
        <button type="button" className="charge" onClick={() => void game.charge()}
          disabled={!game.editable || !table || table.balance >= TOP_UP_BELOW}
          aria-label="무료 충전" title="잔액이 100칩 미만일 때 충전할 수 있어요">+충전</button>
      </div>
    </div>

    <div className="roulette-layout">
    <div className="roulette-stage">
      <div className={`roulette-wheel-slot${lifted ? ' lifted' : ''}`} onClick={() => { if (phase !== 'rolling') setLifted(false); }}>
        <RouletteWheelView number={result?.number ?? null} roundNo={result?.roundNo ?? 0} rolling={phase === 'rolling'} />
      </div>
      <div className="roulette-side">
        {finished && <div className={`outcome outcome-${result.outcome === 'LOSE' ? 'lose' : result.outcome === 'PUSH' ? 'push' : 'win'}`} role="status">
          <p><b className={`result-${result.color.toLowerCase()}`}>{result.number}</b> {COLOR_NAME[result.color]} · {formatChips(result.total)}칩 중 {result.outcome === 'LOSE' && result.payout > 0 ? '손실' : OUTCOME[result.outcome]}
            {result.payout > 0 && <> · {formatChips(result.payout)}칩 지급</>}</p>
          {result.bets.some((bet) => bet.won) && <ul className="roulette-wins">
            {result.bets.filter((bet) => bet.won).map((bet) => <li key={bet.spot}>{spotName(bet.spot)} {formatChips(bet.amount)} ×{bet.multiplier} · {formatChips(bet.payout)}칩</li>)}
          </ul>}
        </div>}
        <div className="roulette-history" aria-label="최근 결과">
          <p className="road-title">RECENT</p>
          {game.history.length
            ? <ol>{game.history.map((n, i) => <li key={i} className={`result-${color(n).toLowerCase()}`}>{n}</li>)}</ol>
            : <p className="muted">이번 접속의 결과가 여기 쌓여요.</p>}
        </div>
      </div>
    </div>

    <div className="roulette-play">
    <p className="label roulette-board-title">BET BOARD · 합계 <b className="stake">{formatChips(game.total)}칩</b> <span className="muted">자리를 누르면 고른 칩이 올라가요</span></p>
    <div className="roulette-board" role="group" aria-label="베팅 판">
      {BOARD.map((cell) => {
        const amount = layout[cell.spot] ?? 0;
        const n = Number(cell.spot);
        const kind = cell.spot in OUTSIDE_INFO ? 'outside' : `number num-${color(n).toLowerCase()}`;
        const hit = finished && covers(cell.spot, result.number);
        return <button key={cell.spot} type="button" disabled={!game.editable}
          className={`board-cell ${kind}${hit ? ' hit' : ''}${amount ? ' has-bet' : ''}`}
          style={{ '--hc': cell.h[0], '--hr': cell.h[1], '--vc': cell.v[0], '--vr': cell.v[1] } as CSSProperties}
          aria-label={`${spotName(cell.spot)}${amount ? `, ${formatChips(amount)}칩 걸림` : ''}`}
          onClick={() => game.place(cell.spot, chip)}>
          <SpotLabel spot={cell.spot} />
          {amount > 0 && <span className="board-chip" aria-hidden="true">{chipLabel(amount)}</span>}
        </button>;
      })}
    </div>

    <div className="roulette-controls">
    <div className="chip-rack roulette-chips">
      {CHIP_VALUES.map((value) => <button key={value} type="button" className={`chip-button${chip === value ? ' selected' : ''}`}
        aria-pressed={chip === value} aria-label={`${value.toLocaleString('ko-KR')}칩 고르기`} onClick={() => setChip(value)}>
        <Chip value={value} />
      </button>)}
      <button type="button" className="ghost" disabled={!game.editable || !game.canUndo} onClick={game.undo}>되돌리기</button>
      <button type="button" className="ghost" disabled={!game.editable || !game.total} onClick={game.clear}>초기화</button>
    </div>

    <div className="table-actions">
      {phase === 'uncertain'
        ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : <button type="button" className="primary slot-spin" disabled={!game.editable || Boolean(game.blocked)} onClick={game.start}>
          {phase === 'rolling' || phase === 'spinning' ? '돌아가는 중…' : 'SPIN'}</button>}
      <span role="status" className="table-status">{game.message || status}</span>
    </div>
    </div>
    </div>
    </div>

    <RouletteVoice game={game} />
  </section>;
}
