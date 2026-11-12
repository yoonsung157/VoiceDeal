import { useRef } from 'react';
import { formatChips } from '../../shared/cards';
import { ChipRack } from '../baccarat/ChipRack';
import { RaccoonRunner } from '../crash/RaccoonRunner';
import { LANES, payoutOf, progressAt, RACERS, secondsUntil, standings } from './api';
import type { Lane, RaceView } from './api';
import { RaccoonRaceHelp } from './RaccoonRaceHelp';
import { RaccoonRaceVoice } from './RaccoonRaceVoice';
import { useRaccoonRace } from './useRaccoonRace';

type Game = ReturnType<typeof useRaccoonRace>;

/** 경주로. 너구리는 출발선(왼쪽)에서 결승선(오른쪽)까지 서버가 정한 구간 시각대로 달린다. */
function Track({ game }: { game: Game }) {
  const { view, screen, elapsed, serverNow } = game;
  const splits = view?.splits ?? null;
  const running = screen === 'running';
  const finished = screen === 'finished' || (screen === 'idle' && view?.winner !== null && view?.winner !== undefined);
  // 결과를 보여 주는 동안은 모두 결승선에 둔다(늦게 들어와 출발 시각이 지났어도 같음).
  const time = finished ? Number.MAX_SAFE_INTEGER : running ? elapsed : 0;
  const order = splits ? standings(splits, time) : null;
  const countdown = view?.phase === 'BETTING' ? secondsUntil(view.phaseEndsAt, serverNow) : null;
  const winner = finished ? view?.winner ?? null : null;

  const headline = screen === 'loading' ? '연결하는 중'
    : screen === 'offline' ? '서버에 연결할 수 없어요'
      : running ? '달리는 중!'
        : winner ? `${winner}번 ${RACERS[winner].name} 1등!`
          : screen === 'waiting' ? '출발!'
            : countdown !== null ? `출발까지 ${countdown}초` : '다음 판을 준비하는 중';

  return <div className={`race-track${running ? ' running' : ''}${finished ? ' finished' : ''}`}>
    <div className="race-readout" role="status" aria-live="off"><b>{headline}</b></div>
    <div className="race-lanes">
      {LANES.map((lane) => {
        const progress = splits ? progressAt(splits[lane - 1], time) : 0;
        const place = order ? order.indexOf(lane) + 1 : null;
        const mine = game.mine?.lane === lane;
        return <div key={lane} className={`race-lane${winner === lane ? ' winner' : ''}${winner && winner !== lane ? ' lost' : ''}${mine ? ' mine' : ''}`}
          data-lane={lane}>
          <span className="race-lane-label">{lane}</span>
          <div className={`race-runner${running && progress < 1 ? ' moving' : ''}`} style={{ left: `calc(${(progress * 100).toFixed(2)}% * .86)` }}>
            <RaccoonRunner pose={running && progress < 1 ? 'run' : 'ready'} />
            {winner === lane && <span className="race-crown" aria-hidden="true">👑</span>}
          </div>
          {(running || finished) && place !== null && <span className="race-place">{place}등</span>}
        </div>;
      })}
      <div className="race-finish" aria-hidden="true" />
    </div>
  </div>;
}

/** 기록이 아직 없어도(불러오는 중·첫 판) 한 줄 자리를 남겨, 기록이 들어올 때 아래가 밀리지 않게 한다. */
function History({ history }: { history: Lane[] }) {
  return <ol className="crash-history race-history" aria-label="최근 1등(최근 것부터)">
    {!history.length && <li className="history-slot" aria-hidden="true">&nbsp;</li>}
    {history.map((lane, i) => <li key={i} data-lane={lane}>{lane}번 {RACERS[lane].name}</li>)}
  </ol>;
}

/** 1등할 너구리 고르기. 너구리마다 이번 판에 걸린 칩 합을 보여 준다. */
function Picker({ game }: { game: Game }) {
  const { view, screen, lane: picked, mine } = game;
  const editable = screen === 'betting' && !game.busy;
  return <div className="race-picks" role="radiogroup" aria-label="1등할 너구리">
    {LANES.map((lane) => {
      const chosen = mine ? mine.lane === lane : picked === lane;
      return <button key={lane} type="button" role="radio" aria-checked={chosen} data-lane={lane}
        className={`race-pick${chosen ? ' chosen' : ''}`} disabled={!editable} onClick={() => game.pickLane(lane)}>
        <b>{lane}번 {RACERS[lane].name}</b>
        <span className="muted">{RACERS[lane].color} · 걸린 칩 {formatChips(view?.laneTotals[lane - 1] ?? 0)}</span>
      </button>;
    })}
  </div>;
}

function Players({ view }: { view: RaceView | null }) {
  if (!view || !view.players.length) return <p className="crash-players-empty muted">이번 판에 건 사람이 아직 없어요.</p>;
  return <div className="crash-players">
    <p className="label">이번 판 · {view.playerCount}명 · 접속 {view.watchers}명</p>
    <ul>
      {view.players.map((p, i) => <li key={i} className={`${p.me ? 'me ' : ''}${p.outcome === 'WIN' ? 'cashed' : p.outcome === 'LOSE' ? 'lost' : ''}`}>
        <span className="crash-player-name">{p.nickname}{p.me ? ' (나)' : ''}</span>
        <span>{p.lane}번 · {formatChips(p.stake)}칩</span>
        <span className="crash-player-result">{p.outcome === 'WIN' ? `+${formatChips(payoutOf(p.stake))}칩` : p.outcome === 'LOSE' ? '못 맞힘' : '—'}</span>
      </li>)}
    </ul>
  </div>;
}

export function RaccoonRaceTable() {
  const game = useRaccoonRace();
  const { view, screen, mine } = game;
  const stakeBox = useRef<HTMLElement | null>(null);
  const editable = screen === 'betting' && !game.busy;

  const result = mine && mine.outcome !== null
    ? mine.outcome === 'WIN' ? `맞혔어요! ${formatChips(mine.payout ?? 0)}칩을 받았어요.` : `${mine.lane}번이 1등을 못 해 ${formatChips(mine.stake)}칩을 잃었어요.`
    : null;
  const status = game.message || result || (screen === 'betting' ? (game.blocked ?? `맞히면 ${formatChips(payoutOf(game.stake))}칩 · 베팅하기를 누르세요`)
    : screen === 'placed' ? `${mine!.lane}번에 ${formatChips(mine!.stake)}칩을 걸었어요 · 마감 전에는 취소할 수 있어요`
      : screen === 'running' ? (mine ? `${mine.lane}번 ${RACERS[mine.lane].name} 힘내!` : '구경하는 중 · 다음 판에 걸 수 있어요')
        : screen === 'waiting' ? '베팅 마감 · 곧 출발해요' : '');

  const action = screen === 'placed'
    ? <button type="button" className="cancel" disabled={game.busy} onClick={game.cancel}>베팅 취소</button>
    : <button type="button" className="primary slot-spin" disabled={!editable || Boolean(game.blocked)} onClick={() => game.place()}>
      {game.busy ? '보내는 중…' : screen === 'betting'
        ? (game.lane ? `${game.lane}번에 베팅 · ${formatChips(game.stake)}칩` : '너구리를 골라 주세요') : '베팅 시간을 기다리는 중'}</button>;

  return <section className="crash race" aria-labelledby="race-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">LIVE · 모두 같은 판 · 1등 맞히면 2.9배{view?.roundNo ? ` · #${view.roundNo}` : ''}</p>
        <div className="title-row"><h1 id="race-title">너구리 경주 (Raccoon Race)</h1><RaccoonRaceHelp /></div>
      </div>
      {game.link !== 'live' && <span className="live-link">{game.link === 'down' ? '실시간 연결 끊김 · 다시 연결 중' : '실시간 연결 중'}</span>}
    </div>

    <History history={view?.history ?? []} />
    <Track game={game} />
    <Picker game={game} />
    <Players view={view} />
    <RaccoonRaceVoice game={game} />

    <div className="crash-dock">
      <p className="label crash-dock-stake">STAKE · <b className="stake" ref={(el) => { stakeBox.current = el; }}>{formatChips(game.stake)}칩</b>
        <span className="muted"> · 잔액 {formatChips(game.balance)}칩</span></p>
      <div className="chip-rack crash-chips">
        <ChipRack disabled={!editable} target={() => stakeBox.current}
          onAdd={(value) => { if (game.stake + value > game.balance) return false; game.changeStake(game.stake + value); return true; }} />
        <button type="button" className="ghost" disabled={!editable} onClick={() => game.changeStake(0)}>초기화</button>
      </div>
      <div className="table-actions">
        {action}
        <span role="status" className="table-status">{status}</span>
      </div>
    </div>
  </section>;
}
