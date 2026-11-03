import { useEffect, useRef } from 'react';
import type { CSSProperties } from 'react';
import { formatChips } from '../../shared/cards';
import { ChipRack } from '../baccarat/ChipRack';
import { formatMultiplier, msToReach, payoutAt, RUN_UNTIL, secondsUntil, stageOf } from './api';
import type { CrashView, Stage } from './api';
import { CrashHelp } from './CrashHelp';
import { CrashVoice } from './CrashVoice';
import { RaccoonRunner } from './RaccoonRunner';
import type { RunnerPose } from './RaccoonRunner';
import { useCrash } from './useCrash';

const AUTO_PRESETS = [1.5, 2, 3, 5, 10];
const STAGE_TEXT: Record<Stage, string> = { walk: '너구리가 걷는 중', run: '너구리가 뛰는 중!', rocket: '로켓 발사!' };

/** 곡선 그래프 좌표(viewBox 400×200). 가로는 지금까지 지난 시간(최소 8초), 세로는 배수의 로그(최소 2배까지 보이게). */
function curve(multiplier: number, growth: number): { path: string; x: number; y: number } {
  const elapsed = msToReach(multiplier, growth);
  const span = Math.max(8000, elapsed);
  const top = Math.log(Math.max(2, multiplier * 1.15));
  const point = (ms: number) => {
    const m = Math.exp(growth * ms / 1000);
    return [ms / span * 380 + 10, 190 - Math.log(m) / top * 170] as const;
  };
  const steps = 40;
  const points = Array.from({ length: steps + 1 }, (_, i) => point(elapsed * i / steps));
  const [x, y] = points[steps];
  return { path: `M${points.map(([px, py]) => `${px.toFixed(1)},${py.toFixed(1)}`).join(' L')}`, x, y };
}

/** 너구리가 무대에서 있을 자리(%). 걷고 뛰는 동안은 왼쪽에서 가운데로 가고, 로켓을 타면 위로 날아오른다. */
function runnerPlace(multiplier: number): CSSProperties {
  const walkProgress = Math.min(1, Math.log(multiplier) / Math.log(RUN_UNTIL));
  const left = 6 + walkProgress * 40;
  const lift = multiplier < RUN_UNTIL ? 0 : Math.min(1, Math.log(multiplier / RUN_UNTIL) / Math.log(100 / RUN_UNTIL));
  return { left: `${left}%`, bottom: `calc(${18 + lift * 52}% )` };
}

function CrashStage({ game }: { game: ReturnType<typeof useCrash> }) {
  const { view, screen, multiplier, serverNow } = game;
  const crashed = screen === 'crashed' && view?.crashPoint !== null && view?.crashPoint !== undefined;
  const reachedMax = crashed && view!.crashPoint! >= (view?.maxMultiplier ?? 100);
  const stage: Stage = stageOf(multiplier);
  const moving = screen === 'running';
  const pose: RunnerPose = moving || crashed ? stage : 'ready';
  const line = view && (moving || crashed) ? curve(multiplier, view.growth) : null;
  const countdown = view?.phase === 'BETTING' ? secondsUntil(view.phaseEndsAt, serverNow) : null;
  const myCashout = game.mine?.cashout ?? null;

  const headline = screen === 'loading' ? '연결하는 중'
    : screen === 'offline' ? '서버에 연결할 수 없어요'
      : moving || crashed ? formatMultiplier(multiplier)
        : screen === 'waiting' ? '출발!'
          : countdown !== null ? `출발까지 ${countdown}초` : '다음 판을 준비하는 중';
  const sub = crashed ? (reachedMax ? '100배 도달! 남은 사람 모두 100배' : '펑! 터졌어요')
    : moving ? STAGE_TEXT[stage] : screen === 'betting' || screen === 'placed' ? '베팅 시간' : '';

  return <div className={`crash-stage stage-${stage}${moving ? ' moving' : ''}${crashed ? (reachedMax ? ' max' : ' crashed') : ''}`}>
    <div className="crash-stars" aria-hidden="true" />
    <div className="crash-streaks" aria-hidden="true" />
    <div className="crash-ground" aria-hidden="true" />
    {line && <svg className="crash-graph" viewBox="0 0 400 200" preserveAspectRatio="none" aria-hidden="true">
      <path d={`${line.path} L${line.x.toFixed(1)},190 L10,190Z`} className="crash-graph-fill" />
      <path d={line.path} className="crash-graph-line" />
    </svg>}
    <div className="crash-runner" style={runnerPlace(moving || crashed ? multiplier : 1)}>
      <RaccoonRunner pose={pose} />
      {crashed && !reachedMax && <span className="crash-boom" aria-hidden="true">💥</span>}
    </div>
    <div className="crash-readout" role="status" aria-live="off">
      <b className="crash-multiplier">{headline}</b>
      {sub && <span className="crash-sub">{sub}</span>}
      {myCashout !== null && <span className="crash-mine">내 멈춤 {formatMultiplier(myCashout)}</span>}
    </div>
  </div>;
}

function History({ history }: { history: number[] }) {
  if (!history.length) return null;
  return <ol className="crash-history" aria-label="최근 터진 배수(최근 것부터)">
    {history.map((m, i) => <li key={i} className={m >= 10 ? 'high' : m >= 2 ? 'mid' : 'low'}>{formatMultiplier(m)}</li>)}
  </ol>;
}

function Players({ view }: { view: CrashView | null }) {
  if (!view || !view.players.length) return <p className="crash-players-empty muted">이번 판에 건 사람이 아직 없어요.</p>;
  return <div className="crash-players">
    <p className="label">이번 판 · {view.playerCount}명 · 접속 {view.watchers}명</p>
    <ul>
      {view.players.map((p, i) => <li key={i} className={`${p.me ? 'me ' : ''}${p.cashout !== null ? 'cashed' : p.outcome === 'LOSE' ? 'lost' : ''}`}>
        <span className="crash-player-name">{p.nickname}{p.me ? ' (나)' : ''}</span>
        <span>{formatChips(p.stake)}칩</span>
        <span className="crash-player-result">{p.cashout !== null ? `${formatMultiplier(p.cashout)} · +${formatChips(payoutAt(p.stake, p.cashout))}` : p.outcome === 'LOSE' ? '터짐' : '—'}</span>
      </li>)}
    </ul>
  </div>;
}

export function CrashTable() {
  const game = useCrash();
  const { view, screen, mine, live, multiplier } = game;
  const stakeBox = useRef<HTMLElement | null>(null);
  const editable = screen === 'betting' && !game.busy;

  // 스페이스바로도 멈출 수 있다(입력 칸에 있을 때는 빼고).
  const cashoutRef = useRef(game.cashout);
  cashoutRef.current = game.cashout;
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.code !== 'Space' || event.repeat) return;
      const target = event.target as HTMLElement | null;
      if (target && /^(INPUT|TEXTAREA|SELECT|BUTTON)$/.test(target.tagName)) return;
      if (cashoutRef.current()) event.preventDefault();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);

  const result = mine && mine.outcome !== null
    ? mine.cashout !== null ? `${formatMultiplier(mine.cashout)}에 멈춰 ${formatChips(mine.payout ?? 0)}칩을 받았어요.`
      : `멈추지 못해 ${formatChips(mine.stake)}칩을 잃었어요.`
    : null;
  const status = game.message || result || (screen === 'betting' ? (game.blocked ?? '금액을 정하고 베팅하기를 누르세요')
    : screen === 'placed' ? `${formatChips(mine!.stake)}칩을 걸었어요${mine!.autoCashout ? ` · ${formatMultiplier(mine!.autoCashout)}에 자동 멈춤` : ''} · 마감 전에는 취소할 수 있어요`
      : screen === 'running' ? (live ? '터지기 전에 멈추기를 누르세요 (스페이스바도 돼요)' : '구경하는 중 · 다음 판에 걸 수 있어요')
        : screen === 'waiting' ? '베팅 마감 · 곧 출발해요' : '');

  const action = screen === 'placed'
    ? <button type="button" className="cancel" disabled={game.busy} onClick={game.cancel}>베팅 취소</button>
    : screen === 'running' && live
      ? <button type="button" className="primary crash-cashout" disabled={game.busy} onClick={game.cashout}>
        멈추기 · {formatChips(payoutAt(mine!.stake, multiplier))}칩</button>
      : <button type="button" className="primary slot-spin" disabled={!editable || Boolean(game.blocked)} onClick={() => game.place()}>
        {game.busy ? '보내는 중…' : screen === 'betting' ? `베팅하기 · ${formatChips(game.stake)}칩` : '베팅 시간을 기다리는 중'}</button>;

  return <section className="crash" aria-labelledby="crash-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">LIVE · 모두 같은 판 · 최대 100배{view?.roundNo ? ` · #${view.roundNo}` : ''}</p>
        <div className="title-row"><h2 id="crash-title">너구리 크래시 (Crash)</h2><CrashHelp /></div>
      </div>
      {game.link !== 'live' && <span className="live-link">{game.link === 'down' ? '실시간 연결 끊김 · 다시 연결 중' : '실시간 연결 중'}</span>}
    </div>

    <History history={view?.history ?? []} />
    <CrashStage game={game} />

    <div className="crash-board">
      <div className="crash-bet">
        <p className="label">STAKE · <b className="stake" ref={(el) => { stakeBox.current = el; }}>{formatChips(game.stake)}칩</b>
          <span className="muted"> · 잔액 {formatChips(game.balance)}칩</span></p>
        <div className="chip-rack crash-chips">
          <ChipRack disabled={!editable} target={() => stakeBox.current}
            onAdd={(value) => { if (game.stake + value > game.balance) return false; game.changeStake(game.stake + value); return true; }} />
          <button type="button" className="ghost" disabled={!editable} onClick={() => game.changeStake(0)}>초기화</button>
        </div>
        <p className="label">AUTO · 자동 멈춤 <span className="muted">{game.auto ? `${formatMultiplier(game.auto)}에 서버가 대신 멈춰요` : '끔 (직접 멈추기)'}</span></p>
        <div className="crash-auto" role="group" aria-label="자동 멈춤 배수">
          <button type="button" className={game.auto === null ? 'selected' : ''} disabled={!editable} onClick={() => game.changeAuto(null)}>끔</button>
          {AUTO_PRESETS.map((m) => <button key={m} type="button" className={game.auto === m ? 'selected' : ''} disabled={!editable}
            onClick={() => game.changeAuto(m)}>{m}배</button>)}
          <input type="number" min="1.01" max="100" step="0.01" inputMode="decimal" aria-label="자동 멈춤 배수 직접 입력"
            placeholder="직접" disabled={!editable} value={game.auto !== null && !AUTO_PRESETS.includes(game.auto) ? game.auto : ''}
            onChange={(event) => { const v = event.target.value; game.changeAuto(v === '' ? null : Number(v)); }} />
        </div>
        <div className="table-actions">
          {action}
          <span role="status" className="table-status">{status}</span>
        </div>
      </div>
      <Players view={view} />
    </div>

    <CrashVoice game={game} />
  </section>;
}
