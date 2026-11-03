import { useEffect, useRef, useState } from 'react';
import type { CSSProperties } from 'react';
import raccoonFace from '../../shared/assets/raccoon-face.svg';
import { formatChips } from '../../shared/cards';
import { Chip, ChipRack } from '../baccarat/ChipRack';
import { chipStack } from '../baccarat/chips';
import type { HuntResult } from './api';
import { CAVES, CAVE_LABELS, winPayout } from './caves';
import type { Cave } from './caves';
import { RaccoonHuntHelp } from './RaccoonHuntHelp';
import { RaccoonHuntVoice } from './RaccoonHuntVoice';
import { useRaccoonHunt } from './useRaccoonHunt';
import type { RaccoonHuntPhase, Scene } from './useRaccoonHunt';

const TOP_UP_BELOW = 100;
const STATUS: Partial<Record<RaccoonHuntPhase, string>> = {
  loading: '너구리 찾기 정보를 불러오는 중', playing: '너구리가 동굴로 가는 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  hunting: '너구리가 땅굴 속을 돌아다니는 중', offline: '서버에 연결할 수 없어요',
};
// 가운데 결과를 띄우는 시간. styles.css의 .result-banner 사라지는 애니메이션(2.2초 + 0.3초)과 맞춘다.
const RESULT_SHOW_MS = 2500;

// 장면 좌표(SVG viewBox 300×180). 동굴 입구는 땅 위, 동굴 아래 땅굴 지점은 땅속에 있다.
const VIEW_W = 300;
const VIEW_H = 180;
const CAVE_X: Record<Cave, number> = { 1: 60, 2: 150, 3: 240 };
const GROUND_Y = 58;
const MOUTH_Y = 50;
const TUNNEL_Y = 128;
const at = (x: number, y: number): CSSProperties => ({ left: `${x / VIEW_W * 100}%`, top: `${y / VIEW_H * 100}%` });

/** 땅 위 동굴 3개와 그 아래를 잇는 땅굴. 동굴 입구를 눌러도 그 동굴을 고른다. */
function Burrow({ scene, picked, exit, onPick, disabled }: {
  scene: Scene | null; picked: Cave | null; exit: Cave | null; onPick: (cave: Cave) => void; disabled: boolean;
}) {
  const out = scene ? scene.path.length + 1 : -1;
  const step = scene?.step ?? -1;
  const underground = scene && step >= 1 && step <= scene.path.length ? scene.path[step - 1] : null;
  // 너구리: 연출 전에는 땅 위 가운데에서 기다리고, 들어갈 때는 들어간 동굴 입구, 나온 뒤에는 나온 동굴 위에 있다.
  const raccoon = !scene ? { style: at(150, 22), cls: 'waiting' }
    : step === 0 ? { style: at(CAVE_X[scene.path[0]], MOUTH_Y - 6), cls: 'entering' }
      : step === out ? { style: at(CAVE_X[scene.path[scene.path.length - 1]], MOUTH_Y - 24), cls: 'popped' } : null;
  return <div className="rh-burrow">
    <svg viewBox={`0 0 ${VIEW_W} ${VIEW_H}`} aria-hidden="true">
      <rect className="rh-sky" x="0" y="0" width={VIEW_W} height={GROUND_Y} />
      <rect className="rh-soil" x="0" y={GROUND_Y} width={VIEW_W} height={VIEW_H - GROUND_Y} />
      <path className="rh-grass" d={`M0 ${GROUND_Y} H${VIEW_W}`} />
      {/* 땅굴: 동굴마다 아래로 내려가는 굴, 가로로 잇는 굴, 왼쪽과 오른쪽을 바로 잇는 깊은 굴 */}
      {CAVES.map((c) => <path key={c} className="rh-tunnel" d={`M${CAVE_X[c]} ${MOUTH_Y + 8} V${TUNNEL_Y}`} />)}
      <path className="rh-tunnel" d={`M${CAVE_X[1]} ${TUNNEL_Y} H${CAVE_X[3]}`} />
      <path className="rh-tunnel" d={`M${CAVE_X[1]} ${TUNNEL_Y} Q${CAVE_X[2]} ${VIEW_H + 20} ${CAVE_X[3]} ${TUNNEL_Y}`} />
      {CAVES.map((c) => <g key={c} className={`rh-cave${picked === c ? ' picked' : ''}${exit === c ? ' exit' : ''}`}
        onClick={() => { if (!disabled) onPick(c); }}>
        <path className="rh-mound" d={`M${CAVE_X[c] - 36} ${GROUND_Y + 1} Q${CAVE_X[c]} ${MOUTH_Y - 34} ${CAVE_X[c] + 36} ${GROUND_Y + 1} Z`} />
        <ellipse className="rh-mouth" cx={CAVE_X[c]} cy={MOUTH_Y + 2} rx="17" ry="12" />
        <text className="rh-cave-no" x={CAVE_X[c]} y={GROUND_Y + 16}>{c}</text>
      </g>)}
    </svg>
    {underground && <span className="rh-glow" style={at(CAVE_X[underground], TUNNEL_Y)} aria-hidden="true" />}
    {/* 너구리 그림은 상점 기본 카드 뒷면의 너구리 얼굴과 같다. */}
    {raccoon && <img className={`rh-raccoon ${raccoon.cls}`} style={raccoon.style} src={raccoonFace} alt="" aria-hidden="true" />}
  </div>;
}

/** 너구리가 나온 판의 결과를 화면 가운데 크게 잠시 띄운다. 새로고침으로 되찾은 결과는 띄우지 않는다. */
function useResultBanner(phase: RaccoonHuntPhase, result: HuntResult | null) {
  const [banner, setBanner] = useState<HuntResult | null>(null);
  const previous = useRef(phase);
  useEffect(() => {
    const was = previous.current;
    previous.current = phase;
    if (phase !== 'done') { setBanner(null); return; }
    if (was !== 'hunting' || !result) return;
    setBanner(result);
    const timer = window.setTimeout(() => setBanner(null), RESULT_SHOW_MS);
    return () => window.clearTimeout(timer);
  }, [phase, result]);
  return [banner, () => setBanner(null)] as const;
}

/** 화면 가운데 결과. 아래쪽 결과 문구가 같은 내용을 읽어 주므로 화면 낭독기에는 숨긴다. 누르면 바로 닫힌다. */
function ResultBanner({ result, onClose }: { result: HuntResult; onClose: () => void }) {
  const win = result.outcome === 'WIN';
  return <div className="result-banner-layer" aria-hidden="true">
    <div className={`result-banner result-${win ? 'player' : 'banker'}`} onClick={onClose}>
      <p className="result-winner">{win ? 'FOUND!' : 'MISSED'}</p>
      <p className="result-korean">{win ? '찾았다!' : '놓쳤어요'}</p>
      <p className="result-score"><img className="rh-banner-face" src={raccoonFace} alt="" /> {CAVE_LABELS[result.exitCave]}</p>
      <p className={`result-mine outcome-${win ? 'win' : 'lose'}`}>
        {win ? `+${formatChips(result.payout - result.stake)}칩 · ${formatChips(result.payout)}칩 지급` : `-${formatChips(result.stake)}칩`}</p>
    </div>
  </div>;
}

export function RaccoonHuntTable() {
  const game = useRaccoonHunt();
  const stacks = useRef<Partial<Record<Cave, HTMLElement | null>>>({});
  const { table, result, phase, cave, stake, scene } = game;
  const done = phase === 'done' && result;
  const busy = ['playing', 'retrying', 'hunting'].includes(phase);
  const status = STATUS[phase] ?? (done ? '' : game.blocked ?? '시작할 수 있어요');
  const [banner, closeBanner] = useResultBanner(phase, result);

  const caveButton = (key: Cave) => {
    const selected = cave === key;
    const stack = selected && stake ? chipStack(stake) : [];
    const exit = done && result.exitCave === key;
    return <button key={key} type="button" role="radio" aria-checked={selected}
      className={`rh-spot${selected ? ' selected' : ''}${exit ? ' win' : ''}${selected && stake ? ' has-bet' : ''}`}
      disabled={!game.editable} onClick={() => game.pick(key)}
      aria-label={`${CAVE_LABELS[key]}${selected && stake ? `, ${formatChips(stake)}칩` : ''}${exit ? ', 너구리가 나온 동굴' : ''}`}>
      <span className="spot-label">{key}번 · {CAVE_LABELS[key]}</span>
      <span className="spot-odds">2.9배</span>
      <span className="chip-stack" ref={(el) => { stacks.current[key] = el; }}>
        {stack.map((value, i) => <Chip key={i === stack.length - 1 ? `top-${stake}` : i} value={value} mini />)}
      </span>
      {selected && stake ? <span className={`zone-stake${done && result.payout > 0 ? ' paid' : ''}`}>{formatChips(stake)}</span> : null}
    </button>;
  };

  return <section className="raccoon-hunt" aria-labelledby="rh-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">3 CAVES · ONE BURROW · PAYS 2.9×</p>
        <div className="title-row"><h2 id="rh-title">너구리 찾기 (Raccoon Hunt)</h2><RaccoonHuntHelp /></div>
      </div>
      <button type="button" className="charge" onClick={() => void game.charge()}
        disabled={!game.editable || !table || table.balance >= TOP_UP_BELOW}
        aria-label="무료 충전" title="잔액이 100칩 미만일 때 충전할 수 있어요">+충전</button>
    </div>

    <div className="rh-field" aria-busy={busy}>
      <Burrow scene={scene} picked={cave} exit={done ? result.exitCave : null} onPick={game.pick} disabled={!game.editable} />
      {game.history.length > 0 && <div className="rh-history" aria-label={`최근 나온 동굴: ${game.history.join(', ')}`}>
        <span className="label">최근</span>
        {game.history.slice(-10).map((c, i) => <b key={i} className={`rh-history-dot rh-history-${c}`}>{c}</b>)}
      </div>}
    </div>

    {banner && <ResultBanner result={banner} onClose={closeBanner} />}

    {done && <p className={`outcome outcome-${result.outcome === 'WIN' ? 'win' : 'lose'}`} role="status">
      너구리는 {CAVE_LABELS[result.exitCave]}에서 나왔어요 · {CAVE_LABELS[result.cave]}에 {formatChips(result.stake)}칩
      {' · '}{result.outcome === 'WIN' ? <>찾았다! {formatChips(result.payout)}칩 지급</> : '놓쳤어요'}
    </p>}

    <div className="rh-board" role="radiogroup" aria-label="너구리가 나올 동굴">
      {CAVES.map(caveButton)}
    </div>

    <p className="label rh-chips-label">CHIPS · <b className="stake">{formatChips(stake)}칩</b> <span className="muted">
      {cave ? `${CAVE_LABELS[cave]}에 걸기 · 맞히면 ${formatChips(winPayout(stake))}칩 (100~10,000)` : '너구리가 나올 동굴을 먼저 골라 주세요'}</span></p>
    <div className="chip-rack">
      <ChipRack disabled={!game.editable || !cave} onAdd={game.add}
        target={() => (cave && stacks.current[cave]) || null} />
      <button type="button" className="ghost" disabled={!game.editable || stake === 0} onClick={game.undo}>되돌리기</button>
      <button type="button" className="ghost" disabled={!game.editable || stake === 0} onClick={game.clear}>초기화</button>
    </div>

    <div className="table-actions">
      {phase === 'uncertain'
        ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : <button type="button" className="primary slot-spin" disabled={!game.editable || Boolean(game.blocked)} onClick={game.start}>
          {busy ? '진행 중…' : result ? '같은 베팅으로 다시' : 'HIDE!'}</button>}
      <span role="status" className="table-status">{game.message || status}</span>
    </div>

    <RaccoonHuntVoice game={game} />
  </section>;
}
