import { GameVoice } from '../voice/GameVoice';
import type { useDragonTiger } from './useDragonTiger';
import { parseDragonTigerCommand } from './voiceCommand';

type Game = ReturnType<typeof useDragonTiger>;

/** 공유 드래곤 타이거 테이블의 음성 베팅. 자리에 칩을 올리고 “걸어”로 이번 판에 건다. “취소”는 건 베팅을 물린다. */
export function DragonTigerVoice({ game }: { game: Game }) {
  return <GameVoice id="dt-voice-title" title="VOICE BET" talkLabel="누르고 베팅 말하기" mockLabel="가짜 응답 (“드래곤 천 걸어”)"
    help="예: “드래곤 천”, “타이거 오백”, “타이 백”, “같은 무늬 타이 백”으로 자리에 올리고 “걸어”로 걸기, “취소”"
    ready={Boolean(game.view) && !game.busy} capture={game.voiceTicket} mockPhrase={() => '드래곤 천 걸어'}
    apply={(transcript, ticket) => game.applyVoice(parseDragonTigerCommand(transcript), ticket)} />;
}
