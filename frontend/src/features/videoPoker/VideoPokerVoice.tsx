import { GameVoice } from '../voice/GameVoice';
import type { useVideoPoker } from './useVideoPoker';
import { parseVoiceCommand } from './voiceCommand';

type Game = ReturnType<typeof useVideoPoker>;

/** 가짜 응답은 지금 할 수 있는 대표 명령을 돌려줘 실제 마이크 없이도 흐름을 시험할 수 있게 한다. */
const mockTranscript = (game: Game) => game.inRound ? '1번 2번 남기고 바꿔' : '천';

/** 비디오 포커의 음성 명령. 카드 고르기·바꾸기는 바로 하고, 금액은 바로 바꾸며, 시작은 확인 없이 바로 한다. */
export function VideoPokerVoice({ game }: { game: Game }) {
  return <GameVoice id="vp-voice-title" title="VOICE PLAY" talkLabel="누르고 명령 말하기" mockLabel="가짜 응답 (지금 상황의 대표 명령)"
    help="예: “천”(금액만 말해도 바로 시작), “1번 3번 남겨”, “바꿔”, “1번 2번 남기고 바꿔”, “3번 바꿔”, “다 바꿔”, “다 남겨”"
    ready={!game.busy && Boolean(game.table)} capture={game.voiceTicket} mockPhrase={() => mockTranscript(game)}
    apply={(transcript, ticket) => { const outcome = game.applyVoice(parseVoiceCommand(transcript), ticket); return { ...outcome, follow: outcome.start }; }}
    onFollow={game.confirmVoiceStart} />;
}
