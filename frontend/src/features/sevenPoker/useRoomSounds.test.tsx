// @vitest-environment jsdom
import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';

const played = vi.hoisted(() => [] as string[]);
vi.mock('../../shared/sound/engine', () => ({ playSound: (name: string) => { played.push(name); return true; } }));
import { useRoomSounds } from './useRoomSounds';

afterEach(() => { cleanup(); played.length = 0; });

type Room = Parameters<typeof useRoomSounds>[0];
const player = (seatNo: number, more: Partial<{ folded: boolean; contributed: number; payout: number | null }> = {}) =>
  ({ seatNo, folded: false, contributed: 100, payout: null, ...more });
const room = (hand: Partial<NonNullable<NonNullable<Room>['hand']>> | null, seats = 2): Room => ({
  roomId: 7, mySeatNo: 1, seats: Array.from({ length: seats }, (_, i) => ({ seatNo: i + 1 })),
  hand: hand && { roundId: 1, phase: 'BETTING', actorSeatNo: 2, deadlineAt: '2026-11-05T00:00:20Z', players: [player(1), player(2)], ...hand },
});
function Sounds({ value, cards = 0, now = Date.parse('2026-11-05T00:00:00Z') }: { value: Room; cards?: number; now?: number }) {
  useRoomSounds(value, cards, now);
  return null;
}

it('처음 그릴 때는 조용하고, 누가 들어오면 문 소리, 새 판이면 섞는 소리와 앤티 칩 소리', () => {
  const view = render(<Sounds value={room(null)} />);
  view.rerender(<Sounds value={room(null, 3)} />);
  view.rerender(<Sounds value={room({}, 3)} />);
  expect(played).toEqual(['join', 'shuffle', 'chip']);
});

it('내 차례가 되면 알림, 남은 5초부터 경고, 칩을 내거나 폴드하면 그 소리', () => {
  const view = render(<Sounds value={room({})} cards={4} />);
  view.rerender(<Sounds value={room({ actorSeatNo: 1, deadlineAt: '2026-11-05T00:00:20Z' })} cards={6} />);
  view.rerender(<Sounds value={room({ actorSeatNo: 1, deadlineAt: '2026-11-05T00:00:20Z' })} cards={6} now={Date.parse('2026-11-05T00:00:16Z')} />);
  view.rerender(<Sounds value={room({ actorSeatNo: 2, players: [player(1, { contributed: 300 }), player(2, { folded: true })] })} cards={6} />);
  expect(played).toEqual(['cardDeal', 'turn', 'hurry', 'chip', 'fold']);
});

it('판이 끝나면 팟 소리, 칩을 내고 못 받았으면 짐 소리', () => {
  const view = render(<Sounds value={room({})} />);
  view.rerender(<Sounds value={room({ phase: 'SETTLED', actorSeatNo: null, players: [player(1, { payout: 0 }), player(2, { payout: 200 })] })} />);
  expect(played).toEqual(['chipStack', 'lose']);
});
