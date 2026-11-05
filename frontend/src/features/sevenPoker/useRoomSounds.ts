import { useKeySound, useGrowSound } from '../../shared/sound/useSound';

/** 세븐 포커·텍사스 홀덤·하이로우 방 화면이 같이 쓰는 모양(방 상태에서 소리에 필요한 것만). */
interface RoomLike {
  roomId: number; mySeatNo: number | null; seats: { seatNo: number }[];
  hand: {
    roundId: number; phase: string; actorSeatNo: number | null; deadlineAt: string | null;
    players: { seatNo: number; folded: boolean; contributed: number; payout: number | null }[];
  } | null;
}

/**
 * 멀티 포커 방의 소리. 서버가 알려 준 방 상태가 바뀔 때 화면과 같은 순간에 낸다.
 * 들어옴·나감, 새 판(카드 섞기), 카드가 한 장 더 보일 때, 누가 칩을 낼 때·폴드할 때, 내 차례(알림음 — 탭이 가려져도 남),
 * 내 차례 남은 5초(2초부터 급하게), 판이 끝나 팟을 가져갈 때, 내가 졌을 때.
 * cards는 지금 보이는 카드 수(공개 카드·뒷면 포함), now는 화면이 남은 시간을 그리는 시각이다.
 */
export function useRoomSounds(room: RoomLike | null, cards: number, now: number) {
  const hand = room?.hand ?? null;
  const roundId = hand?.roundId ?? null;
  useGrowSound(room?.seats.length ?? 0, 'join', room?.roomId);
  useGrowSound(-(room?.seats.length ?? 0), 'leave', room?.roomId);
  useKeySound(roundId, 'shuffle');
  useGrowSound(cards, 'cardDeal', roundId);
  const players = hand?.players ?? [];
  useGrowSound(players.reduce((sum, p) => sum + p.contributed, 0), 'chip', roundId, 1);
  useGrowSound(players.filter((p) => p.folded).length, 'fold', roundId);

  const settled = hand?.phase === 'SETTLED';
  const myTurn = Boolean(hand && !settled && room?.mySeatNo !== null && hand.actorSeatNo === room?.mySeatNo);
  useKeySound(myTurn ? hand?.deadlineAt : null, 'turn');
  const left = myTurn && hand?.deadlineAt ? Math.ceil((Date.parse(hand.deadlineAt) - now) / 1000) : null;
  useKeySound(left !== null && left > 0 && left <= 5 ? `${hand?.deadlineAt}-${left}` : null, 'hurry', left !== null && left <= 2 ? 1 : 0);

  const me = players.find((p) => p.seatNo === room?.mySeatNo);
  useKeySound(settled ? roundId : null, 'chipStack', 2);
  useKeySound(settled && me && me.contributed > 0 && !me.payout ? `${roundId}-lose` : null, 'lose');
}
