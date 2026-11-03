import { GameVoice } from '../voice/GameVoice';
import type { useRoulette } from './useRoulette';
import { parseRouletteCommand } from './voiceCommand';

type Game = ReturnType<typeof useRoulette>;

/** 룰렛의 음성 베팅. 자리와 금액은 바로 판에 놓고 돌리기는 확인 없이 바로 한다(슬롯 음성 스핀과 같은 방식). */
export function RouletteVoice({ game }: { game: Game }) {
  return <GameVoice id="roulette-voice-title" title="VOICE BET" talkLabel="누르고 베팅 말하기" mockLabel="가짜 응답 (“빨강에 천”)"
    help="예: “빨강에 천”, “17번에 오백”, “3열에 오백 걸고 돌려”, “베팅 취소”"
    ready={game.editable} capture={game.voiceTicket} mockPhrase={() => '빨강에 천'}
    apply={(transcript, ticket) => { const outcome = game.applyVoice(parseRouletteCommand(transcript), ticket); return { ...outcome, follow: outcome.spin }; }}
    onFollow={game.confirmVoiceSpin} />;
}
