import { GameVoice } from '../voice/GameVoice';
import type { useUltimateHoldem } from './useUltimateHoldem';
import { parseUltimateCommand } from './voiceCommand';

type Game = ReturnType<typeof useUltimateHoldem>;

/** 가짜 응답은 지금 할 수 있는 대표 명령을 돌려줘 실제 마이크 없이도 흐름을 시험할 수 있게 한다. */
const mockTranscript = (game: Game) => game.inRound ? (game.round?.phase === 'RIVER' ? '플레이' : '체크') : '앤티 오백 걸고 시작';

/** 얼티밋 홀덤 음성 명령. 플레이·체크·폴드는 바로 하고, 금액은 바로 바꾸며, 시작은 확인 없이 바로 한다(비디오 포커와 같은 방식). */
export function UltimateHoldemVoice({ game }: { game: Game }) {
  return <GameVoice id="uth-voice-title" title="VOICE PLAY" talkLabel="누르고 명령 말하기" mockLabel="가짜 응답 (지금 상황의 대표 명령)"
    help="예: “앤티 오백 걸고 시작”, “트립스 백”, “4배”, “3배”, “체크”, “2배”, “플레이”, “폴드”"
    ready={!game.busy && Boolean(game.table)} capture={game.voiceTicket} mockPhrase={() => mockTranscript(game)}
    apply={(transcript, ticket) => { const outcome = game.applyVoice(parseUltimateCommand(transcript), ticket); return { ...outcome, follow: outcome.start }; }}
    onFollow={game.confirmVoiceStart} />;
}
