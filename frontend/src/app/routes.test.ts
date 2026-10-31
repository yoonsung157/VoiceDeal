import { expect, it } from 'vitest';
import { parseRoute } from './routes';

it.each([
  ['', 'home'], ['#', 'home'], ['#/', 'home'], ['#/baccarat', 'baccarat'], ['#baccarat', 'baccarat'],
  ['#/baccarat/', 'baccarat'], ['#/voice-lab', 'voice-lab'], ['#/voice-lab?x=1', 'voice-lab'],
  ['#/blackjack', 'blackjack'], ['#/blackjack/', 'blackjack'], ['#/roulette', 'home'], ['#/BACCARAT', 'home'],
])('%s → %s', (hash, route) => expect(parseRoute(hash)).toBe(route));
