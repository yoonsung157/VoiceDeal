import { expect, it } from 'vitest';
import { parseRoomId, parseRoute } from './routes';

it.each([
  ['', 'home'], ['#', 'home'], ['#/', 'home'], ['#/baccarat', 'baccarat'], ['#baccarat', 'baccarat'],
  ['#/baccarat/', 'baccarat'], ['#/voice-lab', 'voice-lab'], ['#/voice-lab?x=1', 'voice-lab'],
  ['#/blackjack', 'blackjack'], ['#/blackjack/', 'blackjack'], ['#/seven-poker', 'seven-poker'], ['#/seven-poker/12', 'seven-poker'], ['#/slot', 'slot'], ['#/sic-bo', 'sic-bo'], ['#/sicbo', 'home'], ['#/ultimate-holdem', 'ultimate-holdem'], ['#/holdem', 'holdem'], ['#/holdem/7', 'holdem'], ['#/ultimateholdem', 'home'], ['#/dragon-tiger', 'dragon-tiger'], ['#/dragontiger', 'home'], ['#/raccoon-hunt', 'raccoon-hunt'], ['#/raccoonhunt', 'home'], ['#/my', 'my'], ['#/my/', 'my'], ['#/roulette', 'roulette'], ['#/video-poker', 'video-poker'], ['#/video-poker/', 'video-poker'], ['#/videopoker', 'home'], ['#/roulette/', 'roulette'], ['#/ROULETTE', 'home'], ['#/BACCARAT', 'home'],
])('%s → %s', (hash, route) => expect(parseRoute(hash)).toBe(route));

it.each([
  ['#/seven-poker', null], ['#/seven-poker/12', 12], ['#seven-poker/3/', 3], ['#/seven-poker/abc', null], ['#/blackjack/12', null],
])('방 번호 %s → %s', (hash, roomId) => expect(parseRoomId(hash)).toBe(roomId));
