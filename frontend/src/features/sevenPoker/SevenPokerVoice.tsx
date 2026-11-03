import { GameVoice } from '../voice/GameVoice';
import type { RoomView } from './api';
import { myPlayer } from './flow';
import type { useSevenPokerRoom } from './useSevenPoker';
import { decideVoice, parseVoiceCommand, voiceTicket } from './voiceCommand';

type Game = ReturnType<typeof useSevenPokerRoom>;

/** 가짜 응답은 지금 할 수 있는 대표 명령을 돌려줘 실제 마이크 없이도 흐름을 시험할 수 있게 한다. */
function mockTranscript(room: RoomView | null): string {
  const hand = room?.hand;
  if (hand?.phase === 'CHOICE') return '첫 번째 버리고 세 번째 공개';
  if (hand?.myActions.CALL !== undefined) return '콜';
  if (hand?.myActions.CHECK !== undefined) return '체크';
  return '다이';
}

/** 세븐 포커 방의 음성 명령. 행동·초이스 모두 버튼과 같은 요청을 바로 보낸다. */
export function SevenPokerVoice({ game }: { game: Game }) {
  const me = game.room ? myPlayer(game.room) : null;
  const running = Boolean(game.room?.hand && game.room.hand.phase !== 'SETTLED');
  return <GameVoice id="sp-voice-title" title="VOICE PLAY" talkLabel="누르고 명령 말하기" mockLabel="가짜 응답 (지금 상황의 대표 명령)"
    help="예: “체크”, “삥”, “콜”, “따당”, “하프”, “다이”, “첫 번째 버리고 세 번째 공개” · 말하는 동안 차례가 바뀌면 보내지 않아요"
    ready={!game.busy && running && Boolean(me && !me.folded)} capture={() => voiceTicket(game.room)} mockPhrase={() => mockTranscript(game.room)}
    apply={(transcript, ticket) => {
      const decision = game.busy
        ? { kind: 'reject' as const, message: '지금은 처리 중이라 음성 결과를 적용하지 않았어요.' }
        : decideVoice(parseVoiceCommand(transcript), ticket, game.room);
      if (decision.kind === 'play') game.play(decision.action);
      else if (decision.kind === 'pick') game.pick(decision.discard, decision.open);
      return { message: decision.message, applied: decision.kind !== 'reject' };
    }} />;
}
