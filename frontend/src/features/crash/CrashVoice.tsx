import { GameVoice } from '../voice/GameVoice';
import type { useCrash } from './useCrash';
import { parseCrashCommand } from './voiceCommand';

type Game = ReturnType<typeof useCrash>;

/** 크래시 음성 명령. 금액을 말하면 바로 걸고, 오르는 동안 “멈춰”로 멈춘다. */
export function CrashVoice({ game }: { game: Game }) {
  return <GameVoice id="crash-voice-title" title="VOICE" talkLabel="누르고 말하기" mockLabel="가짜 응답 (“천 걸어” / 오르는 중 “멈춰”)"
    help="예: “천”(금액만 말해도 바로 걸려요), “5천 베팅”, “취소”, 오르는 동안 “멈춰” · 말을 글자로 바꾸는 데 1~2초 걸려 그만큼 늦게 멈춰요"
    ready={Boolean(game.view)} capture={game.voiceTicket} mockPhrase={() => game.screen === 'running' ? '멈춰' : '천 걸어'}
    apply={(transcript, ticket) => {
      const command = parseCrashCommand(transcript);
      // "멈춰"는 말하는 동안 판이 그대로면 금액 버전과 관계없이 지금 배수로 멈춘다.
      const current = game.voiceTicket();
      return game.applyVoice(command, command.kind === 'cashout' && ticket.roundId === current.roundId ? current : ticket);
    }} />;
}
