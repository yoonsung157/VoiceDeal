import { GameVoice } from '../voice/GameVoice';
import type { useRaccoonHunt } from './useRaccoonHunt';
import { parseRaccoonHuntCommand } from './voiceCommand';

type Game = ReturnType<typeof useRaccoonHunt>;

/** 너구리 찾기 음성 베팅. 동굴과 금액은 바로 바꾸고 시작은 확인 없이 바로 한다(드래곤 타이거 음성 베팅과 같은 방식). */
export function RaccoonHuntVoice({ game }: { game: Game }) {
  return <GameVoice id="rh-voice-title" title="VOICE BET" talkLabel="누르고 베팅 말하기" mockLabel="가짜 응답 (“가운데 동굴 천 걸고 시작”)"
    help="예: “가운데 동굴 천”, “3번 오백”, “왼쪽”, “시작”"
    ready={game.editable} capture={game.voiceTicket} mockPhrase={() => '가운데 동굴 천 걸고 시작'}
    apply={(transcript, ticket) => { const outcome = game.applyVoice(parseRaccoonHuntCommand(transcript), ticket); return { ...outcome, follow: outcome.start }; }}
    onFollow={game.confirmVoiceStart} />;
}
