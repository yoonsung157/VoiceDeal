import { GameVoice } from '../voice/GameVoice';
import type { useSicBo } from './useSicBo';
import { parseSicBoCommand } from './voiceCommand';

type Game = ReturnType<typeof useSicBo>;

/** 다이사이 음성 베팅. 자리에 칩을 바로 올리고 굴리기는 확인 없이 바로 한다(슬롯 음성 스핀과 같은 방식). */
export function SicBoVoice({ game }: { game: Game }) {
  return <GameVoice id="sicbo-voice-title" title="VOICE BET" talkLabel="누르고 베팅 말하기" mockLabel="가짜 응답 (“대 천 걸고 굴려”)"
    help="예: “대 천”, “합계 십 오백”, “삼 트리플 백”, “사 오 조합”, “굴려”"
    ready={game.editable} capture={game.voiceTicket} mockPhrase={() => '대 천 걸고 굴려'}
    apply={(transcript, ticket) => { const outcome = game.applyVoice(parseSicBoCommand(transcript), ticket); return { ...outcome, follow: outcome.roll }; }}
    onFollow={game.confirmVoiceRoll} />;
}
