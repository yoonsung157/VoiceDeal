import { GameVoice } from '../voice/GameVoice';
import type { useSlot } from './useSlot';
import { parseSpinCommand } from './voiceCommand';

type Game = ReturnType<typeof useSlot>;

/** 슬롯의 음성 스핀. 금액은 바로 정하고 시작은 확인 없이 바로 한다(바카라 음성 베팅과 같은 방식). */
export function SlotVoice({ game }: { game: Game }) {
  return <GameVoice id="slot-voice-title" title="VOICE SPIN" talkLabel="누르고 스핀 말하기" mockLabel="가짜 응답 (“천 스핀”)"
    help="예: “천”(금액만 말해도 바로 스핀), “오백으로 돌려”, “스핀”"
    ready={game.editable} capture={game.voiceTicket} mockPhrase={() => '천 스핀'}
    apply={(transcript, ticket) => { const outcome = game.applyVoice(parseSpinCommand(transcript), ticket); return { ...outcome, follow: outcome.spin }; }}
    onFollow={game.confirmVoiceSpin} />;
}
