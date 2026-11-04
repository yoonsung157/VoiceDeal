import { GameVoice } from '../voice/GameVoice';
import type { useBlackjack } from './useBlackjack';
import { parseVoiceCommand } from './voiceCommand';

type Game = ReturnType<typeof useBlackjack>;

/** 가짜 응답은 지금 할 수 있는 대표 명령을 돌려줘 실제 마이크 없이도 흐름을 시험할 수 있게 한다. */
function mockTranscript(game: Game): string {
  if (game.round?.phase === 'INSURANCE') return '보험 안 들어';
  if (game.inRound) return '히트';
  return '천 칩';
}

/** 블랙잭 테이블의 음성 명령. 행동은 바로 실행하고, 금액은 바로 바꾸며, 시작은 확인 없이 바로 한다. */
export function BlackjackVoice({ game }: { game: Game }) {
  return <GameVoice id="bj-voice-title" title="VOICE PLAY" talkLabel="누르고 명령 말하기" mockLabel="가짜 응답 (지금 상황의 대표 명령)"
    help="예: “히트”, “스탠드”, “더블”, “스플릿”, “보험 안 들어”, “천”(금액만 말해도 바로 시작)"
    ready={!game.busy && Boolean(game.table)} capture={game.voiceTicket} mockPhrase={() => mockTranscript(game)}
    apply={(transcript, ticket) => { const outcome = game.applyVoice(parseVoiceCommand(transcript), ticket); return { ...outcome, follow: outcome.start }; }}
    onFollow={game.confirmVoiceStart} />;
}
