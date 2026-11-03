import { expect, it } from 'vitest';
import { parseBetCommand } from '../baccarat/voiceCommand';
import { parseVoiceCommand as parseBlackjack } from '../blackjack/voiceCommand';
import { parseSpinCommand } from '../slot/voiceCommand';
import { parseVoiceCommand as parseVideoPoker } from '../videoPoker/voiceCommand';

// 화면·도움말에 보여 주는 음성 예시("칩" 없이)가 실제로 그대로 알아들어지는지 확인한다.
it('칩 없이 말한 예시 문장을 알아듣는다', () => {
  expect(parseBetCommand('뱅커에 오백')).toMatchObject({ kind: 'bet', target: 'BANKER', stake: 500 });
  expect(parseBetCommand('플레이어 천 걸고 시작')).toMatchObject({ kind: 'bet', target: 'PLAYER', stake: 1000, start: true });
  expect(parseBlackjack('천 걸고 시작')).toMatchObject({ kind: 'bet', stake: 1000, start: true });
  expect(parseSpinCommand('천 스핀')).toMatchObject({ stake: 1000 });
  expect(parseSpinCommand('오백으로 돌려')).toMatchObject({ stake: 500 });
  expect(parseVideoPoker('천 걸고 시작')).toEqual({ kind: 'bet', stake: 1000, start: true });
});
