import { useEffect, useRef, useState } from 'react';
import type { Card } from '../../shared/api/client';
import { cardFace, formatChips } from '../../shared/cards';
import { LINK_TEXT } from '../sevenPoker/SevenPokerLobby';
import type { Hand, Player, RoomView } from './api';
import {
  ACTION_LABELS, BET_SECONDS, MAX_SEATS, STREET_LABELS, WARN_SECONDS, canStart, clampRaise, myPlayer, positionTags,
  raisePresets, revealAbove, rotateToMe, seatName, secondsLeft,
} from './flow';
import { HoldemHelp } from './HoldemHelp';
import { HoldemVoice } from './HoldemVoice';
import { LOBBY_HREF, useHoldemRoom } from './useHoldem';
import type { RoomPhase } from './useHoldem';
import { SeatAvatar } from '../../shared/ui/SeatAvatar';
import { NameTag } from '../../shared/ui/NameTag';
import { useRoomSounds } from '../sevenPoker/useRoomSounds';

const STATUS: Partial<Record<RoomPhase, string>> = {
  loading: '방 정보를 불러오는 중', sending: '처리 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  offline: '서버에 연결할 수 없어요',
};

/** 마감이 있을 때만 0.25초마다 다시 그린다. */
function useNow(active: boolean): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!active) return;
    setNow(Date.now());
    const id = setInterval(() => setNow(Date.now()), 250);
    return () => clearInterval(id);
  }, [active]);
  return now;
}

function CardView({ card }: { card: Card | null }) {
  if (!card) return <div className="card back" aria-label="뒤집힌 카드" />;
  const face = cardFace(card);
  return <div className={`card face${face.red ? ' red' : ''}`} aria-label={face.label}><span>{face.rank}</span><span>{face.suit}</span></div>;
}

function Timer({ seconds }: { seconds: number }) {
  const warn = seconds <= WARN_SECONDS;
  return <div className={`poker-timer${warn ? ' warn' : ''}`} role="timer" aria-label={`남은 시간 ${seconds}초`}>
    <div className="poker-timer-bar" style={{ width: `${Math.min(100, (seconds / BET_SECONDS) * 100)}%` }} />
    <span>{seconds}초{warn && ' · 서두르세요!'}</span>
  </div>;
}

function PlayerSeat({ room, player, hand }: { room: RoomView; player: Player; hand: Hand }) {
  const seat = room.seats.find((s) => s.seatNo === player.seatNo);
  const mine = player.seatNo === room.mySeatNo;
  const acting = hand.phase === 'BETTING' && hand.actorSeatNo === player.seatNo;
  const won = hand.pots.some((pot) => pot.winnerSeatNos.includes(player.seatNo));
  const cards: (Card | null)[] = player.holeCards.length === 2 ? player.holeCards : player.folded ? [] : [null, null];
  return <div className={`poker-seat he-seat${mine ? ' mine' : ''}${acting ? ' acting' : ''}${player.folded ? ' folded' : ''}${won ? ' winner' : ''}`}>
    <SeatAvatar avatar={seat?.avatar} />
    <p className="hand-title">
      {seatName(room.seats, player.seatNo)}{mine && ' (나)'}
      {positionTags(hand, player.seatNo).map((tag) => <span key={tag} className={`he-pos he-pos-${tag.toLowerCase()}`}>{tag}</span>)}
      {seat?.host && <span className="seat-tag">방장</span>}
      {seat?.away && <span className="seat-tag">자리 비움</span>}
      {seat?.leaving && <span className="seat-tag">나가는 중</span>}
      {acting && <span className="turn-tag">차례</span>}
    </p>
    <div className="hand-cards poker-cards">{cards.map((card, i) => <CardView key={i} card={card} />)}</div>
    <p className="seat-chips">보유 {formatChips(player.stack)}{player.streetBet > 0 && <> · 베팅 <b>{formatChips(player.streetBet)}</b></>}</p>
    {player.folded ? <p className="seat-result">폴드</p>
      : player.allIn ? <p className="seat-result he-allin">올인</p>
        : player.handName && <p className="seat-hand">{player.handName}</p>}
    {player.folded && player.handName && <p className="seat-hand">{player.handName}</p>}
    {!player.folded && player.allIn && player.handName && <p className="seat-hand">{player.handName}</p>}
    {player.payout !== null && player.payout > 0 && <p className="seat-win">+{formatChips(player.payout)}칩</p>}
  </div>;
}

function Settlement({ room, hand, now }: { room: RoomView; hand: Hand; now: number }) {
  const next = secondsLeft(room.nextHandAt, now);
  return <div className="outcome poker-settlement" role="status">
    {hand.pots.map((pot, i) => <p key={i}>
      {hand.pots.length > 1 ? (i === 0 ? '메인 팟' : `사이드 팟${hand.pots.length > 2 ? ` ${i}번` : ''}`) : '팟'} {formatChips(pot.amount)}칩 →{' '}
      <b>{pot.winnerSeatNos.map((seatNo) => seatName(room.seats, seatNo)).join(' · ')}</b>
      {pot.winnerSeatNos.length > 1 && ' (나눠 가짐)'}
      {' '}(수수료 {formatChips(pot.fee)}칩 · {pot.shares.map(formatChips).join(' / ')}칩)
    </p>)}
    {!hand.showdown && <p className="muted">끝까지 가지 않아 카드는 공개하지 않아요.</p>}
    {next !== null ? <p className="muted">다음 판이 {next}초 뒤 시작돼요.</p> : <p className="muted">방장이 시작하면 다음 판이 열려요.</p>}
  </div>;
}

/** 내 차례의 행동 칸. 레이즈는 빠른 선택이나 직접 입력한 총액(50칩 단위)으로 보낸다. */
/**
 * 내 차례의 행동 칸. 휴대폰 폭에서는 화면 아래에 붙어(sticky) 보드·자리를 보면서 바로 누를 수 있다(2026-11-03 사용자 결정).
 * 붙어 있는 동안 위쪽 팟 칸의 시간이 안 보일 수 있어 남은 초를 머리줄에 함께 보여 준다.
 */
function ActionBar({ hand, me, busy, seconds, onPlay }: { hand: Hand; me: Player; busy: boolean; seconds: number | null; onPlay: (action: 'FOLD' | 'CHECK' | 'CALL' | 'RAISE' | 'ALL_IN', amount?: number) => void }) {
  const presets = raisePresets(hand, me);
  const [raiseTo, setRaiseTo] = useState<number>(hand.minRaiseTo ?? 0);
  useEffect(() => { setRaiseTo(hand.minRaiseTo ?? 0); }, [hand.roundId, hand.version, hand.minRaiseTo]);
  const valid = clampRaise(hand, raiseTo) === raiseTo;
  const has = (action: keyof typeof ACTION_LABELS) => hand.myActions[action] !== undefined;
  const bar = useRef<HTMLDivElement>(null);
  // 차례가 올 때마다(판 버전마다 새로 그려짐) 휴대폰에서 붙은 칸이 내 카드를 가리면 카드가 보이게 조금 내린다(2026-11-04 점검).
  useEffect(() => {
    const cards = document.querySelector('.he-seat.mine .hand-cards');
    if (!bar.current || !cards || getComputedStyle(bar.current).position !== 'sticky') return;
    const by = revealAbove(cards.getBoundingClientRect().bottom, bar.current.getBoundingClientRect().top);
    if (by > 0) window.scrollBy({ top: by, behavior: 'smooth' });
  }, []);
  return <div ref={bar} className="he-actions" role="group" aria-label="행동">
    <p className="he-actions-head"><b>내 차례</b>{seconds !== null && <span className={seconds <= 5 ? 'hurry' : undefined}> · {seconds}초</span>}
      <span className="muted"> · 팟 {formatChips(hand.pot)}</span></p>
    <div className="poker-actions">
      {has('FOLD') && <button type="button" className="ghost" disabled={busy} onClick={() => onPlay('FOLD')}>폴드</button>}
      {has('CHECK') && <button type="button" disabled={busy} onClick={() => onPlay('CHECK')}>체크</button>}
      {has('CALL') && <button type="button" disabled={busy} onClick={() => onPlay('CALL')}>콜 <small>{formatChips(hand.myActions.CALL ?? 0)}</small></button>}
      {has('ALL_IN') && <button type="button" className="he-allin-button" disabled={busy} onClick={() => onPlay('ALL_IN')}>
        올인 <small>{formatChips(hand.myActions.ALL_IN ?? 0)}</small></button>}
    </div>
    {has('RAISE') && hand.minRaiseTo !== null && hand.maxRaiseTo !== null && <div className="he-raise">
      <div className="he-raise-presets">
        {/* 빠른 선택은 누르면 그 금액으로 바로 레이즈한다(2026-11-03 사용자 지시). 직접 정한 금액만 아래 레이즈 버튼으로 낸다. */}
        {presets.map((p) => <button key={p.label} type="button" className="ghost" disabled={busy}
          onClick={() => onPlay('RAISE', p.to)}>{p.label} {formatChips(p.to)}</button>)}
      </div>
      <label className="he-raise-input">레이즈 총액
        <input type="number" min={hand.minRaiseTo} max={hand.maxRaiseTo - 50} step={50} value={raiseTo} disabled={busy}
          onChange={(e) => setRaiseTo(Number(e.target.value))} />
      </label>
      <button type="button" className="primary" disabled={busy || !valid} onClick={() => onPlay('RAISE', raiseTo)}>
        {formatChips(raiseTo)}까지 레이즈</button>
      {!valid && <p className="muted">{formatChips(hand.minRaiseTo)}~{formatChips(hand.maxRaiseTo - 50)}칩, 50칩 단위예요. 전부는 올인으로 내요.</p>}
    </div>}
  </div>;
}

export function HoldemRoom({ roomId }: { roomId: number }) {
  const game = useHoldemRoom(roomId);
  const room = game.room;
  const hand = room?.hand ?? null;
  const deadline = hand && hand.phase !== 'SETTLED' ? hand.deadlineAt : room?.nextHandAt ?? null;
  const now = useNow(deadline !== null);
  // 홀덤은 보드 카드와 내 홀 카드(남의 카드는 쇼다운에만 보임).
  useRoomSounds(room, (hand?.board.length ?? 0) + (hand?.players.reduce((sum, p) => sum + p.holeCards.length, 0) ?? 0), now);

  if (game.phase === 'gone') return <section className="poker-room">
    <p className="status">방이 닫혔거나 없는 방이에요.</p>
    <a className="button primary" href={LOBBY_HREF}>방 목록으로</a>
  </section>;
  if (!room) return <section className="poker-room">
    <p className="status">{game.message || STATUS[game.phase] || '불러오는 중'}</p>
    {game.phase === 'offline' && <button type="button" className="primary" onClick={game.reload}>다시 연결</button>}
  </section>;

  const me = myPlayer(room);
  const running = hand !== null && hand.phase !== 'SETTLED';
  const seconds = running ? secondsLeft(hand.deadlineAt, now) : null;
  const myTurn = Boolean(hand && hand.phase === 'BETTING' && me && hand.actorSeatNo === me.seatNo);
  const inHand = Boolean(running && me && !me.folded);
  const waiting = room.seats.filter((seat) => !hand?.players.some((p) => p.seatNo === seat.seatNo));
  const board: (Card | null)[] = Array.from({ length: 5 }, (_, i) => hand?.board[i] ?? null);
  const status = STATUS[game.phase]
    ?? (myTurn ? '내 차례예요. 행동을 골라 주세요.'
      : running ? `${seatName(room.seats, hand.actorSeatNo ?? 0)} 차례예요.`
      : room.seats.length < 2 ? '다른 사람이 들어오길 기다리는 중이에요.'
      : hand ? '판이 끝났어요.'
      : canStart(room, game.me.id) ? '게임 시작을 누르면 첫 판이 열려요.' : '방장이 첫 판을 시작하길 기다리는 중이에요.');

  return <section className="poker-room holdem-room" aria-labelledby="poker-room-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">TEXAS HOLD'EM · NO-LIMIT 50/100 · ROOM #{room.roomId}{hand && ` · ${hand.roundNo}번째 판`}</p>
        <div className="title-row"><h2 id="poker-room-title">{room.name}</h2><HoldemHelp /></div>
        <p className={`link-status link-${game.link}`}>{LINK_TEXT[game.link]}</p>
      </div>
    </div>

    <div className="felt he-felt">
      <div className="he-board-row">
        <div className="hand-cards he-board" aria-label="보드 카드">{board.map((card, i) => <CardView key={i} card={card} />)}</div>
        <div className="he-pot">
          <p><span className="label">POT</span> <b>{formatChips(hand?.pot ?? 0)}칩</b></p>
          {running && <p className="muted">{STREET_LABELS[hand.street]} · 현재 베팅 {formatChips(hand.currentBet)}</p>}
          {seconds !== null && <Timer seconds={seconds} />}
        </div>
      </div>
    </div>

    <div className="poker-seats he-seats">
      {hand ? rotateToMe(hand.players, room.mySeatNo).map((player) => <PlayerSeat key={player.seatNo} room={room} player={player} hand={hand} />)
        : rotateToMe(room.seats, room.mySeatNo).map((seat) => <div key={seat.seatNo} className={`poker-seat he-seat${seat.seatNo === room.mySeatNo ? ' mine' : ''}`}>
          <SeatAvatar avatar={seat.avatar} />
          <p className="hand-title"><NameTag name={seat.nickname} frame={seat.nameFrame} color={seat.nameColor} />{seat.seatNo === room.mySeatNo && ' (나)'}{seat.host && <span className="seat-tag">방장</span>}</p>
          <p className="muted">첫 판을 기다리는 중</p>
        </div>)}
    </div>
    {hand && waiting.length > 0 && <p className="muted">다음 판부터 참여: {waiting.map((s) => s.nickname).join(', ')}</p>}

    {hand?.phase === 'SETTLED' && <Settlement room={room} hand={hand} now={now} />}

    {myTurn && hand && me && <ActionBar key={`${hand.roundId}-${hand.version}`} hand={hand} me={me} busy={game.busy} seconds={seconds} onPlay={game.play} />}

    {inHand && <HoldemVoice game={game} />}

    <div className="table-actions">
      {game.phase === 'uncertain' ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : room.mySeatNo === null ? <button type="button" className="primary" disabled={game.busy || room.seats.length >= MAX_SEATS} onClick={game.join}>
          {room.seats.length >= MAX_SEATS ? '가득 참' : '자리에 앉기'}</button>
        : <>
          {canStart(room, game.me.id) && <button type="button" className="primary" disabled={game.busy} onClick={game.start}>
            {hand ? '다음 판 바로 시작' : '게임 시작'}</button>}
          <button type="button" className="ghost" disabled={game.busy || room.seats.find((s) => s.seatNo === room.mySeatNo)?.leaving}
            onClick={game.leave} title={inHand ? '이 판은 내 차례에 폴드로 처리되고, 판이 끝나면 자리에서 일어나요' : undefined}>
            {inHand ? '다이하고 나가기' : '자리에서 일어나기'}</button>
        </>}
      <a className="back-link inline" href={LOBBY_HREF}>방 목록</a>
      <span role="status" className="table-status">{game.message || status}</span>
    </div>
  </section>;
}
