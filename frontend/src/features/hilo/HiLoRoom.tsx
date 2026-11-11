import { useEffect, useState } from 'react';
import { cardFace, formatChips } from '../../shared/cards';
import type { Declaration, Hand, Player, RoomView } from './api';
import {
  ACTION_LABELS, WARN_SECONDS, actionButtons, canStart, cardSlots, choiceReady, myPlayer, rotateToMe, seatName,
  secondsLeft, streetLabel, DECLARE_LABELS, DECLARE_SECONDS, SIDE_LABELS,
} from './flow';
import type { CardSlot } from './flow';
import { LINK_TEXT } from './HiLoLobby';
import { HiLoVoice } from './HiLoVoice';
import { LOBBY_HREF, useHiLoRoom } from './useHiLo';
import type { RoomPhase } from './useHiLo';
import { HiLoHelp } from './HiLoHelp';
import { useRoomSounds } from '../sevenPoker/useRoomSounds';
import { SeatAvatar } from '../../shared/ui/SeatAvatar';
import { NameTag } from '../../shared/ui/NameTag';

const STATUS: Partial<Record<RoomPhase, string>> = {
  loading: '방 정보를 불러오는 중', sending: '처리 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  offline: '서버에 연결할 수 없어요',
};
const CHOICE_TOTAL_SECONDS = 15;
const BET_TOTAL_SECONDS = 20;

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

function CardView({ slot }: { slot: CardSlot }) {
  if (slot.kind === 'back') return <div className="card back" aria-label="숨은 카드" />;
  const face = cardFace(slot.card);
  return <div className={`card face${face.red ? ' red' : ''}${slot.hidden ? ' down' : ''}`}
    aria-label={slot.hidden ? `${face.label} (나만 보임)` : face.label}><span>{face.rank}</span><span>{face.suit}</span></div>;
}

function Timer({ seconds, total }: { seconds: number; total: number }) {
  const warn = seconds <= WARN_SECONDS;
  return <div className={`poker-timer${warn ? ' warn' : ''}`} role="timer" aria-label={`남은 시간 ${seconds}초`}>
    <div className="poker-timer-bar" style={{ width: `${Math.min(100, (seconds / total) * 100)}%` }} />
    <span>{seconds}초{warn && ' · 서두르세요!'}</span>
  </div>;
}

function PlayerSeat({ room, player, hand }: { room: RoomView; player: Player; hand: Hand }) {
  const seat = room.seats.find((s) => s.seatNo === player.seatNo);
  const mine = player.seatNo === room.mySeatNo;
  const acting = hand.phase === 'BETTING' && hand.actorSeatNo === player.seatNo;
  const won = hand.pots.some((pot) => pot.shares.some((share) => share.seatNo === player.seatNo));
  const handText = player.handName ?? (player.openHandName ? `공개 ${player.openHandName}` : null);
  return <div className={`poker-seat${mine ? ' mine' : ''}${acting ? ' acting' : ''}${player.folded ? ' folded' : ''}${won ? ' winner' : ''}`}>
    <SeatAvatar avatar={seat?.avatar} />
    <p className="hand-title">
      {seatName(room.seats, player.seatNo)}{mine && ' (나)'}
      {seat?.host && <span className="seat-tag">방장</span>}
      {seat?.away && <span className="seat-tag">자리 비움</span>}
      {seat?.leaving && <span className="seat-tag">나가는 중</span>}
      {acting && <span className="turn-tag">차례</span>}
      {player.declaration ? <span className={`hl-decl hl-decl-${player.declaration.toLowerCase()}`}>{DECLARE_LABELS[player.declaration]}</span>
        : hand.phase === 'DECLARE' && !player.folded && <span className="seat-tag">{player.declared ? '선언함' : '고르는 중'}</span>}
    </p>
    <div className="hand-cards poker-cards">{cardSlots(player).map((slot, i) => <CardView key={i} slot={slot} />)}</div>
    <p className="seat-chips">보유 {formatChips(player.stack)} · 이번 베팅 {formatChips(player.streetBet)} · 낸 칩 {formatChips(player.contributed)}</p>
    {player.folded ? <p className="seat-result">다이</p>
      : handText && <p className="seat-hand">{handText}{player.lowName && <> · {player.lowName}</>}</p>}
    {hand.phase === 'CHOICE' && <p className="seat-result">{player.chosen ? '골랐어요' : '고르는 중'}</p>}
    {player.payout !== null && player.payout > 0 && <p className="seat-win">+{formatChips(player.payout)}칩</p>}
  </div>;
}

function ChoicePanel({ player, disabled, onPick }: { player: Player; disabled: boolean; onPick: (discard: number, open: number) => void }) {
  const [discard, setDiscard] = useState<number | null>(null);
  const [open, setOpen] = useState<number | null>(null);
  return <div className="poker-choice" role="group" aria-label="초이스">
    <p>처음 받은 4장 중 <b>버릴 카드</b> 1장과 <b>공개할 카드</b> 1장을 골라 주세요.</p>
    <div className="choice-cards">
      {player.downCards.map((card, i) => {
        const face = cardFace(card);
        return <div key={i} className={`choice-card${discard === i ? ' discard' : ''}${open === i ? ' open' : ''}`}>
          <div className={`card face${face.red ? ' red' : ''}`} aria-label={face.label}><span>{face.rank}</span><span>{face.suit}</span></div>
          <button type="button" className={discard === i ? 'picked' : 'ghost'} aria-pressed={discard === i} disabled={disabled}
            onClick={() => { setDiscard(i); if (open === i) setOpen(null); }}>버리기</button>
          <button type="button" className={open === i ? 'picked' : 'ghost'} aria-pressed={open === i} disabled={disabled}
            onClick={() => { setOpen(i); if (discard === i) setDiscard(null); }}>공개</button>
        </div>;
      })}
    </div>
    <button type="button" className="primary" disabled={disabled || !choiceReady(discard, open)}
      onClick={() => discard !== null && open !== null && onPick(discard, open)}>이대로 고르기</button>
  </div>;
}

/** 선언 칸. 로우·스윙은 숫자가 다른 카드 5장(로우)이 있을 때만 고를 수 있다. */
function DeclarePanel({ me, disabled, onDeclare }: { me: Player; disabled: boolean; onDeclare: (d: Declaration) => void }) {
  const canLow = me.lowName !== null;
  return <div className="hl-declare" role="group" aria-label="선언">
    <p>내 패: <b>{me.handName ?? '—'}</b> · 로우 <b>{me.lowName ?? '없음'}</b></p>
    <div className="poker-actions">
      <button type="button" disabled={disabled} onClick={() => onDeclare('HIGH')}>하이<small> 높은 패로 반</small></button>
      <button type="button" disabled={disabled || !canLow} onClick={() => onDeclare('LOW')}>로우<small> 낮은 패로 반</small></button>
      <button type="button" disabled={disabled || !canLow} onClick={() => onDeclare('SWING')}>스윙<small> 둘 다 이겨야 전부</small></button>
    </div>
    {!canLow && <p className="muted">숫자가 다른 카드 5장이 없어 하이만 선언할 수 있어요.</p>}
  </div>;
}

function Settlement({ room, hand, now }: { room: RoomView; hand: Hand; now: number }) {
  const next = secondsLeft(room.nextHandAt, now);
  return <div className="outcome poker-settlement" role="status">
    {hand.pots.map((pot, i) => <p key={i}>
      {hand.pots.length > 1 ? (i === 0 ? '메인 팟' : `사이드 팟${hand.pots.length > 2 ? ` ${i}번` : ''}`) : '팟'} {formatChips(pot.amount)}칩 (수수료 {formatChips(pot.fee)}칩) →{' '}
      {pot.shares.map((share, j) => <span key={j}>{j > 0 && ' · '}{SIDE_LABELS[share.side]} <b>{seatName(room.seats, share.seatNo)}</b> {formatChips(share.amount)}칩</span>)}
    </p>)}
    {!hand.showdown && <p className="muted">끝까지 가지 않아 숨은 카드는 공개하지 않아요.</p>}
    {next !== null ? <p className="muted">다음 판이 {next}초 뒤 시작돼요.</p> : <p className="muted">방장이 시작하면 다음 판이 열려요.</p>}
  </div>;
}

export function HiLoRoom({ roomId }: { roomId: number }) {
  const game = useHiLoRoom(roomId);
  const room = game.room;
  const hand = room?.hand ?? null;
  const deadline = hand && hand.phase !== 'SETTLED' ? hand.deadlineAt : room?.nextHandAt ?? null;
  const now = useNow(deadline !== null);
  useRoomSounds(room, hand?.players.reduce((sum, p) => sum + p.upCards.length + p.downCount, 0) ?? 0, now);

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
  const buttons = hand && myTurn ? actionButtons(hand) : [];
  const inHand = Boolean(running && me && !me.folded);
  const waiting = room.seats.filter((seat) => !hand?.players.some((p) => p.seatNo === seat.seatNo));
  const status = STATUS[game.phase]
    ?? (myTurn ? '내 차례예요. 행동을 골라 주세요.'
      : hand?.phase === 'CHOICE' ? (me && !me.chosen ? '카드를 골라 주세요.' : '다른 사람이 고르는 중이에요.')
      : hand?.phase === 'DECLARE' ? (me && !me.folded && !me.declared ? '하이·로우·스윙 중 하나를 선언해 주세요.' : '다른 사람이 선언하는 중이에요.')
      : running ? `${seatName(room.seats, hand.actorSeatNo ?? 0)} 차례예요.`
      : room.seats.length < 2 ? '다른 사람이 들어오길 기다리는 중이에요.'
      : hand ? '판이 끝났어요.'
      : canStart(room, game.me.id) ? '게임 시작을 누르면 첫 판이 열려요.' : '방장이 첫 판을 시작하길 기다리는 중이에요.');

  return <section className="poker-room" aria-labelledby="poker-room-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">HI-LO · ROOM #{room.roomId}{hand && ` · ${hand.roundNo}번째 판`}</p>
        <div className="title-row"><h2 id="poker-room-title">{room.name}</h2><HiLoHelp /></div>
        <p className={`link-status link-${game.link}`}>{LINK_TEXT[game.link]}</p>
      </div>
    </div>

    {hand && <div className="poker-pot">
      <p><span className="label">POT</span> <b>{formatChips(hand.pot)}칩</b></p>
      {running && hand.phase === 'BETTING' && <p className="muted">{streetLabel(hand.street)} · 현재 베팅 {formatChips(hand.currentBet)} · 레이즈 {hand.raises}/2</p>}
      {running && hand.phase === 'CHOICE' && <p className="muted">초이스 · 버릴 카드와 공개할 카드 고르기</p>}
      {running && hand.phase === 'DECLARE' && <p className="muted">선언 · 하이·로우·스윙을 모두 동시에 골라요</p>}
      {seconds !== null && <Timer seconds={seconds} total={hand.phase === 'CHOICE' ? CHOICE_TOTAL_SECONDS : hand.phase === 'DECLARE' ? DECLARE_SECONDS : BET_TOTAL_SECONDS} />}
    </div>}

    <div className="poker-seats">
      {hand ? rotateToMe(hand.players, room.mySeatNo).map((player) => <PlayerSeat key={player.seatNo} room={room} player={player} hand={hand} />)
        : rotateToMe(room.seats, room.mySeatNo).map((seat) => <div key={seat.seatNo} className={`poker-seat${seat.seatNo === room.mySeatNo ? ' mine' : ''}`}>
          <SeatAvatar avatar={seat.avatar} />
          <p className="hand-title"><NameTag name={seat.nickname} frame={seat.nameFrame} color={seat.nameColor} />{seat.seatNo === room.mySeatNo && ' (나)'}{seat.host && <span className="seat-tag">방장</span>}</p>
          <p className="muted">첫 판을 기다리는 중</p>
        </div>)}
    </div>
    {hand && waiting.length > 0 && <p className="muted">다음 판부터 참여: {waiting.map((s) => s.nickname).join(', ')}</p>}

    {hand?.phase === 'SETTLED' && <Settlement room={room} hand={hand} now={now} />}

    {hand?.phase === 'DECLARE' && me && !me.folded && !me.declared
      && <DeclarePanel me={me} disabled={game.busy} onDeclare={game.declare} />}

    {hand?.phase === 'CHOICE' && me && !me.chosen && me.downCards.length === 4
      && <ChoicePanel key={hand.roundId} player={me} disabled={game.busy} onPick={game.pick} />}

    {buttons.length > 0 && <div className="poker-actions bet-dock" role="group" aria-label="행동">
      {buttons.map(({ action, amount }) => <button key={action} type="button" className={action === 'DIE' ? 'ghost' : undefined}
        disabled={game.busy} onClick={() => game.play(action)}>
        {ACTION_LABELS[action]}{amount > 0 && <small> +{formatChips(amount)}</small>}
      </button>)}
    </div>}

    {running && me && !me.folded && <HiLoVoice game={game} />}

    <div className="table-actions">
      {game.phase === 'uncertain' ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : room.mySeatNo === null ? <button type="button" className="primary" disabled={game.busy || room.seats.length >= 4} onClick={game.join}>
          {room.seats.length >= 4 ? '가득 참' : '자리에 앉기'}</button>
        : <>
          {canStart(room, game.me.id) && <button type="button" className="primary" disabled={game.busy} onClick={game.start}>
            {hand ? '다음 판 바로 시작' : '게임 시작'}</button>}
          <button type="button" className="ghost" disabled={game.busy || room.seats.find((s) => s.seatNo === room.mySeatNo)?.leaving}
            onClick={game.leave} title={inHand ? '이 판은 내 차례에 다이로 처리되고, 판이 끝나면 자리에서 일어나요' : undefined}>
            {inHand ? '다이하고 나가기' : '자리에서 일어나기'}</button>
        </>}
      <a className="back-link inline" href={LOBBY_HREF}>방 목록</a>
      <span role="status" className="table-status">{game.message || status}</span>
    </div>
  </section>;
}
