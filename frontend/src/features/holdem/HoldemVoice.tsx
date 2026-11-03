import { GameVoice } from '../voice/GameVoice';
import type { RoomView } from './api';
import { myPlayer } from './flow';
import type { useHoldemRoom } from './useHoldem';
import { decideVoice, parseHoldemCommand, voiceTicket } from './voiceCommand';

type Game = ReturnType<typeof useHoldemRoom>;

/** 가짜 응답은 지금 할 수 있는 대표 명령을 돌려줘 실제 마이크 없이도 흐름을 시험할 수 있게 한다. */
function mockTranscript(room: RoomView | null): string {
  const hand = room?.hand;
  if (hand?.myActions.CALL !== undefined) return '콜';
  if (hand?.myActions.CHECK !== undefined) return '체크';
  return '폴드';
}

/** 홀덤 방의 음성 명령. 행동은 버튼과 같은 요청을 바로 보낸다(세븐 포커 음성과 같은 방식). */
export function HoldemVoice({ game }: { game: Game }) {
  const me = game.room ? myPlayer(game.room) : null;
  const running = Boolean(game.room?.hand && game.room.hand.phase !== 'SETTLED');
  return <GameVoice id="sp-voice-title" title="VOICE PLAY" talkLabel="누르고 명령 말하기" mockLabel="가짜 응답 (지금 상황의 대표 명령)"
    help="예: “콜”, “체크”, “레이즈 오백”(이번 라운드 총액), “하프”, “팟”, “올인”, “폴드” · 말하면 바로 보내요"
    ready={!game.busy && running && Boolean(me && !me.folded)} capture={() => voiceTicket(game.room)} mockPhrase={() => mockTranscript(game.room)}
    apply={(transcript, ticket) => {
      const decision = game.busy
        ? { kind: 'reject' as const, message: '지금은 처리 중이라 음성 결과를 적용하지 않았어요.' }
        : decideVoice(parseHoldemCommand(transcript), ticket, game.room);
      if (decision.kind === 'play') game.play(decision.action, decision.amount);
      return { message: decision.message, applied: decision.kind !== 'reject' };
    }} />;
}
