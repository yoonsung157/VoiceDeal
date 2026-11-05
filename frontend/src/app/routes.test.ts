import { expect, it } from 'vitest';
import { parseRoomId, parseRoute } from './routes';

it.each([
  ['', 'home'], ['#', 'home'], ['#/', 'home'], ['#/baccarat', 'baccarat'], ['#baccarat', 'baccarat'],
  ['#/baccarat/', 'baccarat'], ['#/voice-lab', 'voice-lab'], ['#/voice-lab?x=1', 'voice-lab'],
  ['#/blackjack', 'blackjack'], ['#/blackjack/', 'blackjack'], ['#/seven-poker', 'seven-poker'], ['#/seven-poker/12', 'seven-poker'], ['#/slot', 'slot'], ['#/sic-bo', 'sic-bo'], ['#/sicbo', 'home'], ['#/ultimate-holdem', 'ultimate-holdem'], ['#/holdem', 'holdem'], ['#/holdem/7', 'holdem'], ['#/hilo', 'hilo'], ['#/hilo/5', 'hilo'], ['#/hi-lo', 'home'], ['#/ultimateholdem', 'home'], ['#/dragon-tiger', 'dragon-tiger'], ['#/dragontiger', 'home'], ['#/raccoon-hunt', 'raccoon-hunt'], ['#/raccoonhunt', 'home'], ['#/crash', 'crash'], ['#/raccoon-race', 'raccoon-race'], ['#/raccoonrace', 'home'], ['#/crash/', 'crash'], ['#/CRASH', 'home'], ['#/my', 'my'], ['#/my/', 'my'], ['#/friends', 'friends'], ['#/friend', 'home'], ['#/roulette', 'roulette'], ['#/video-poker', 'video-poker'], ['#/video-poker/', 'video-poker'], ['#/videopoker', 'home'], ['#/roulette/', 'roulette'], ['#/ROULETTE', 'home'], ['#/BACCARAT', 'home'],
])('%s → %s', (hash, route) => expect(parseRoute(hash)).toBe(route));

it.each([
  ['#/seven-poker', null], ['#/seven-poker/12', 12], ['#seven-poker/3/', 3], ['#/seven-poker/abc', null], ['#/blackjack/12', null],
])('방 번호 %s → %s', (hash, roomId) => expect(parseRoomId(hash)).toBe(roomId));

it('하이로우 방 번호는 #/hilo/ 주소에서만 읽는다', () => {
  expect(parseRoomId('#/hilo/9', 'hilo')).toBe(9);
  expect(parseRoomId('#/seven-poker/9', 'hilo')).toBeNull();
});
