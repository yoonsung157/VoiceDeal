import type { CSSProperties } from 'react';
import { cardFace, formatChips } from '../../shared/cards';
import type { Outcome } from './api';
import { PAYTABLE, handLabel } from './hands';
import { useVideoPoker } from './useVideoPoker';
import type { TablePhase } from './useVideoPoker';
import { FLIP_MS } from './flow';
import { VideoPokerHelp } from './VideoPokerHelp';
import { VideoPokerVoice } from './VideoPokerVoice';
import { playSound } from '../../shared/sound/engine';
import { chipLevel } from '../../shared/sound/recipes';
import { revealMs, useRevealSpeed } from '../../shared/revealSpeed';

const CHIPS = [100, 1000, 5000, 10_000, 50_000, 100_000];
const STATUS: Partial<Record<TablePhase, string>> = {
  loading: '테이블 정보를 불러오는 중', sending: '처리 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  offline: '서버에 연결할 수 없어요',
};
const OUTCOME: Record<Outcome, string> = { WIN: '당첨', PUSH: '원금 반환', LOSE: '잃음' };

export function VideoPokerTable() {
  const revealSpeed = useRevealSpeed();
  const game = useVideoPoker();
  const { table, round, phase } = game;
  const settled = round?.phase === 'SETTLED' && !game.revealing;
  // 정산된 판은 서버가 돌려준 남긴 자리를, 진행 중인 판은 화면에서 고른 자리를 표시한다.
  const held = round?.phase === 'SETTLED' ? round.held ?? [] : game.held;
  const stake = round?.phase === 'DEALT' ? round.stake : game.stake;
  const status = STATUS[phase] ?? (game.revealing ? '카드를 뒤집는 중'
    : game.inRound ? '남길 카드를 눌러 고른 뒤 바꿔 주세요' : game.blocked ?? '카드를 받을 수 있어요');
  // 뒤집는 중에는 족보를 미리 보여 주지 않는다.
  const shownHand = round && !game.revealing ? round.hand : null;

  return <section className="video-poker" aria-labelledby="vp-title" data-reveal={revealSpeed}>
    <div className="table-hud">
      <div>
        <p className="eyebrow">JACKS OR BETTER · 8/5 · 52-CARD DECK</p>
        <div className="title-row"><h1 id="vp-title">비디오 포커 (Video Poker)</h1><VideoPokerHelp /></div>
      </div>
    </div>

    <div className="vp-layout">
      <div className="felt vp-machine">
        <table className="vp-paytable" aria-label="배당표">
          <tbody>
            {PAYTABLE.filter((row) => row.multiplier > 0).map((row) => <tr key={row.key}
              className={shownHand === row.key ? (settled ? 'hit' : 'current') : undefined}>
              <th scope="row">{row.label}</th>
              <td>×{row.multiplier}</td>
              <td className="vp-pay">{stake > 0 ? formatChips(stake * row.multiplier) : '—'}</td>
            </tr>)}
          </tbody>
        </table>

        <div className="vp-cards" role="group" aria-label="카드 5장">
          {Array.from({ length: 5 }, (_, i) => {
            const card = round?.cards[i];
            const isHeld = held.includes(i);
            const order = game.flipping.indexOf(i);
            const face = card && cardFace(card);
            return <button key={i} type="button" className={`vp-slot${isHeld ? ' held' : ''}`} disabled={!game.canHold}
              aria-pressed={round?.phase === 'DEALT' ? isHeld : undefined}
              aria-label={`${i + 1}번 카드${face ? ` ${face.label}` : ''}${isHeld ? ', 남김' : ''}`} onClick={() => game.toggle(i)}>
              <span className="vp-hold" aria-hidden="true">{isHeld ? 'HOLD' : ''}</span>
              {face
                ? <span key={order >= 0 ? `${round.roundId}:${round.version}` : 'shown'}
                  className={`card face${face.red ? ' red' : ''}${order >= 0 ? ' vp-flip' : ''}`}
                  style={order >= 0 ? { '--flip-delay': `${order * revealMs(FLIP_MS)}ms` } as CSSProperties : undefined}>
                  <span>{face.rank}</span><span>{face.suit}</span></span>
                : <span className="card back" />}
              <span className="vp-no" aria-hidden="true">{i + 1}</span>
            </button>;
          })}
        </div>

        <p className="vp-hand" aria-live="polite">
          {shownHand ? <>{round?.phase === 'DEALT' ? '지금 패' : '최종 패'} · <b>{handLabel(shownHand)}</b></> : ' '}
        </p>
      </div>

      <div className="vp-controls">
        {settled && round && round.outcome && <p className={`outcome outcome-${round.outcome.toLowerCase()}`} role="status">
          {handLabel(round.hand)} · {formatChips(round.stake)}칩 {OUTCOME[round.outcome]}
          {(round.payout ?? 0) > 0 && <> · {formatChips(round.payout ?? 0)}칩 지급</>}
        </p>}

        {!game.inRound && <>
          <p className="label vp-bet-label">BET AMOUNT · <b className="stake">{formatChips(game.stake)}칩</b> <span className="muted">(100칩 이상)</span></p>
          <div className="chips vp-bet-chips">
            {CHIPS.map((amount) => <button key={amount} type="button" disabled={!game.canBet} onClick={() => { game.add(amount); playSound('chip', chipLevel(amount)); }}>+{formatChips(amount)}</button>)}
            <button type="button" className="ghost" disabled={!game.canBet} onClick={game.reset}>초기화</button>
          </div>
        </>}

        <div className="table-actions">
          {phase === 'uncertain' ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
            : phase === 'offline' ? <button type="button" className="primary" onClick={game.reload}>다시 연결</button>
              : game.inRound
                ? <button type="button" className="primary" disabled={!game.canHold} onClick={game.draw}>
                  {phase === 'sending' || phase === 'retrying' ? '바꾸는 중…' : game.held.length === 5 ? '그대로 끝내기' : `바꾸기 (${5 - game.held.length}장)`}</button>
                : <button type="button" className="primary" disabled={!game.canBet || Boolean(game.blocked)} onClick={game.deal}>
                  {phase === 'sending' || phase === 'retrying' ? '받는 중…' : round ? '새 판 받기' : '카드 받기'}</button>}
          <span role="status" className="table-status">{game.message || status}</span>
        </div>
      </div>
    </div>

    <VideoPokerVoice game={game} />
  </section>;
}
