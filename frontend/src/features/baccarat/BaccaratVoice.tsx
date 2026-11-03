import { GameVoice } from '../voice/GameVoice';
import type { useBaccarat } from './useBaccarat';
import { parseBetCommand } from './voiceCommand';

type Game = ReturnType<typeof useBaccarat>;

/** 공유 바카라 테이블의 음성 베팅. 베팅 시간에 자리·금액을 말하면 바로 걸고, “취소”는 건 베팅을 물린다. */
export function BaccaratVoice({ game }: { game: Game }) {
  return <GameVoice id="table-voice-title" title="VOICE BET" talkLabel="누르고 베팅 말하기" mockLabel="가짜 응답 (“뱅커에 500”)"
    help="예: “뱅커에 오백”, “플레이어 천”, “취소” · 베팅 시간에 말하면 바로 걸려요"
    ready={Boolean(game.view) && !game.busy} capture={game.voiceTicket}
    apply={(transcript, ticket) => game.applyVoice(parseBetCommand(transcript), ticket)} />;
}
