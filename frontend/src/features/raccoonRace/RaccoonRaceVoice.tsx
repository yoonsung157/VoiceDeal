import { GameVoice } from '../voice/GameVoice';
import type { useRaccoonRace } from './useRaccoonRace';
import { parseRaceCommand } from './voiceCommand';

type Game = ReturnType<typeof useRaccoonRace>;

/** 너구리 경주 음성 명령. 너구리와 금액을 말하고 “걸어”로 건다. */
export function RaccoonRaceVoice({ game }: { game: Game }) {
  return <GameVoice id="race-voice-title" title="VOICE" talkLabel="누르고 말하기" mockLabel="가짜 응답 (“1번 천 걸어”)"
    help="예: “1번 천 걸어”, “단풍 오백 베팅”, “두 번째 너구리 2천”, “취소”"
    ready={Boolean(game.view)} capture={game.voiceTicket} mockPhrase={() => '1번 천 걸어'}
    apply={(transcript, ticket) => game.applyVoice(parseRaceCommand(transcript), ticket)} />;
}
