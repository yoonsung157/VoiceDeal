import { formatChips } from '../../shared/cards';
import { SYMBOLS } from './api';
import type { Outcome, SlotSymbol } from './api';
import { LINE_NAMES, PAYTABLE, STAKE_PRESETS, STAKE_UNIT, SYMBOL_INFO, winningCells } from './paytable';
import { SlotHelp } from './SlotHelp';
import { SlotVoice } from './SlotVoice';
import { useSlot } from './useSlot';
import type { SlotPhase } from './useSlot';

const TOP_UP_BELOW = 100;
/** 처음 들어왔을 때 보여 줄 화면(가운데 줄에 7). */
const IDLE_REELS: SlotSymbol[][] = [['CHERRY', 'SEVEN', 'BELL'], ['LEMON', 'SEVEN', 'BAR'], ['BELL', 'SEVEN', 'CHERRY']];
const STATUS: Partial<Record<SlotPhase, string>> = {
  loading: '슬롯 정보를 불러오는 중', spinning: '릴이 돌아가는 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  stopping: '릴이 멈추는 중', offline: '서버에 연결할 수 없어요',
};
const OUTCOME: Record<Outcome, string> = { WIN: '당첨', PUSH: '본전', LOSE: '꽝' };
const ROLLING = [...SYMBOLS, ...SYMBOLS];

function SymbolFace({ symbol }: { symbol: SlotSymbol }) {
  const info = SYMBOL_INFO[symbol];
  return <span className={`slot-symbol sym-${symbol.toLowerCase()}`} aria-label={info.name}>{info.face}</span>;
}

export function SlotTable() {
  const game = useSlot();

  const { table, result, phase, stopped } = game;
  const rolling = ['spinning', 'retrying', 'stopping'].includes(phase);
  const finished = phase === 'done' && result;
  const wins = finished ? winningCells(result.lineWins) : new Set<string>();
  const hasWin = Boolean(finished && result.lineWins.length);
  const status = STATUS[phase] ?? (finished ? '' : game.blocked ?? '스핀할 수 있어요');

  return <section className="slot" aria-labelledby="slot-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">3 REELS · 5 LINES · RACCOON WILD</p>
        <div className="title-row"><h2 id="slot-title">슬롯 (Slot)</h2><SlotHelp /></div>
      </div>
      <div className="balance">
        <span className="coin" aria-hidden="true">₩</span>
        <div><p className="label">CHIP BALANCE</p><p className="amount">{table ? formatChips(table.balance) : '—'} 칩</p></div>
        <button type="button" className="charge" onClick={() => void game.charge()}
          disabled={!game.editable || !table || table.balance >= TOP_UP_BELOW}
          aria-label="무료 충전" title="잔액이 100칩 미만일 때 충전할 수 있어요">+충전</button>
      </div>
    </div>

    <div className={`slot-machine${rolling ? ' is-spinning' : ''}${hasWin ? ' is-win' : ''}`}>
      <div className="slot-marquee" aria-hidden="true"><span>RACCOON <b>777</b></span></div>
      <div className="slot-body">
        <div className="slot-cabinet">
          <div className="slot-lines" aria-hidden="true"><span>위</span><span>가운데</span><span>아래</span></div>
          <div className={`slot-window${hasWin ? ' has-win' : ''}`} aria-label="릴" aria-busy={rolling}>
            {[0, 1, 2].map((reel) => {
              const spinningReel = rolling && (phase !== 'stopping' || reel >= stopped);
              const symbols = result ? result.reels[reel] : IDLE_REELS[reel];
              return <div key={reel} className="slot-reel" aria-label={`${reel + 1}번 릴`}>
                {spinningReel
                  ? <div className="reel-roll" aria-hidden="true">{ROLLING.map((s, i) => <div key={i} className="slot-cell"><SymbolFace symbol={s} /></div>)}</div>
                  : symbols.map((s, row) => <div key={row} className={`slot-cell${wins.has(`${reel}-${row}`) ? ' win' : ''}${reel === stopped - 1 && phase === 'stopping' ? ' landed' : ''}`}>
                    <SymbolFace symbol={s} /></div>)}
              </div>;
            })}
          </div>
        </div>
        <button type="button" className="slot-lever" disabled={!game.editable || Boolean(game.blocked) || phase === 'uncertain'}
          onClick={game.start} aria-label="레버 당겨 스핀" title="레버를 당겨 스핀">
          <span className="slot-lever-arm" aria-hidden="true" /><span className="slot-lever-base" aria-hidden="true" />
        </button>
      </div>
      <div className="slot-meter" aria-hidden="true">
        <div><span>BET</span><b>{formatChips(game.stake)}</b></div>
        <div><span>WIN</span><b>{finished ? formatChips(result.payout) : '0'}</b></div>
      </div>
    </div>

    {finished && <div className={`outcome outcome-${result.outcome === 'LOSE' ? 'lose' : result.outcome === 'PUSH' ? 'push' : 'win'}`} role="status">
      <p>{formatChips(result.stake)}칩 스핀 · {OUTCOME[result.outcome]}{result.payout > 0 && <> · {formatChips(result.payout)}칩 지급</>}</p>
      {result.lineWins.length > 0 && <ul className="slot-wins">
        {result.lineWins.map((win) => <li key={win.line}>{LINE_NAMES[win.line]} · <SymbolFace symbol={win.symbol} /> ×{win.multiplier} · {formatChips(win.payout)}칩</li>)}
      </ul>}
    </div>}

    <p className="label">SPIN BET · <b className="stake">{formatChips(game.stake)}칩</b> <span className="muted">한 줄 {formatChips(game.stake / 5)}칩 × 5줄</span></p>
    <div className="slot-stake">
      <button type="button" className="ghost" disabled={!game.editable || game.stake <= STAKE_PRESETS[0]} onClick={() => game.step(-STAKE_UNIT)} aria-label="100칩 내리기">−</button>
      {STAKE_PRESETS.map((amount) => <button key={amount} type="button" className={`stake-pill${game.stake === amount ? ' selected' : ''}`}
        aria-pressed={game.stake === amount} disabled={!game.editable} onClick={() => game.setStake(amount)}>{formatChips(amount)}</button>)}
      <button type="button" className="ghost" disabled={!game.editable || game.stake >= STAKE_PRESETS.at(-1)!} onClick={() => game.step(STAKE_UNIT)} aria-label="100칩 올리기">+</button>
    </div>

    <div className="table-actions">
      {phase === 'uncertain'
        ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : <button type="button" className="primary slot-spin" disabled={!game.editable || Boolean(game.blocked)} onClick={game.start}>
          {rolling ? '돌아가는 중…' : 'SPIN'}</button>}
      <span role="status" className="table-status">{game.message || status}</span>
    </div>

    <SlotVoice game={game} />

    <details className="slot-paytable">
      <summary>배당표 · 줄 5개</summary>
      <p className="muted">같은 그림 3개가 한 줄에 서면 당첨이에요. 🦝 너구리는 모든 그림을 대신해요. 배당은 한 줄 금액(스핀 금액 ÷ 5) 기준이고 원금을 포함해요.</p>
      <table>
        <thead><tr><th>그림</th><th>한 줄 배당</th></tr></thead>
        <tbody>{PAYTABLE.map(([symbol, info]) => <tr key={symbol}>
          <td><SymbolFace symbol={symbol} /><SymbolFace symbol={symbol} /><SymbolFace symbol={symbol} /> {info.name}</td><td>×{info.pay}</td></tr>)}</tbody>
      </table>
      <p className="muted">줄: 위·가운데·아래 가로줄과 ↘·↗ 대각선. 환수율은 약 96%예요.</p>
    </details>
  </section>;
}
