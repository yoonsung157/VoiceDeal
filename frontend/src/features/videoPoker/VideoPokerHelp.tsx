import { HelpDialog } from '../../shared/ui/HelpDialog';
import { PAYTABLE } from './hands';

export function VideoPokerHelp() {
  return <HelpDialog title="비디오 포커 도움말">
    <h3>목표</h3>
    <p>카드 5장을 받고, 남길 카드를 고른 뒤 나머지를 한 번 바꿔서 가장 좋은 포커 족보를 만들어요. 상대 없이 족보만으로 배당을 받아요.</p>
    <ul>
      <li>판마다 52장 한 벌을 새로 섞어요. 바꿔 받는 카드도 같은 벌에서 나와요.</li>
      <li>원페어는 J·Q·K·A 페어(잭 이상)부터 원금을 돌려받아요. 10 이하 페어는 꽝이에요.</li>
      <li>스트레이트에서 A는 가장 높게(10·J·Q·K·A)도, 가장 낮게(A·2·3·4·5)도 쓸 수 있어요.</li>
    </ul>

    <h3>배당 (원금 포함, Jacks or Better 8/5)</h3>
    <table>
      <thead><tr><th>족보</th><th>배수</th></tr></thead>
      <tbody>{PAYTABLE.filter((row) => row.multiplier > 0).map((row) =>
        <tr key={row.key}><td>{row.label}</td><td>×{row.multiplier}{row.multiplier === 1 ? ' (원금 반환)' : ''}</td></tr>)}</tbody>
    </table>
    <p>로열 플러시는 판돈과 상관없이 250배예요. 더블업(당첨금 두 배 도전)은 없어요.</p>

    <h3>하는 방법</h3>
    <ul>
      <li>100칩 단위로 100칩 이상(최대 없음, 잔액까지) 정하고 “카드 받기”를 누르면 칩이 빠지고 5장을 받아요.</li>
      <li>남길 카드를 눌러 HOLD로 표시한 뒤 “바꾸기”를 누르면 나머지가 바뀌고 바로 정산돼요. 5장을 모두 남기면 바꾸지 않고 끝내요.</li>
      <li>카드를 받은 뒤 3시간 동안 바꾸지 않으면 받은 5장 그대로 정산돼요.</li>
    </ul>

    <h3>음성으로 하기</h3>
    <ul>
      <li>VOICE PLAY 버튼을 누른 채 말하고 손을 떼요: “천”(금액만 말해도 바로 시작), “1번 3번 남겨”, “바꿔”, “1번 2번 남기고 바꿔”, “3번 바꿔”(3번만 바꿈), “다 바꿔”, “다 남겨”.</li>
      <li>카드 자리는 왼쪽부터 1~5번이에요. “첫 번째”, “일번”처럼 말해도 돼요.</li>
      <li>남기기·바꾸기는 말하면 바로 실행되고, 새 판 시작만 확인 버튼을 눌러야 진행돼요.</li>
    </ul>
  </HelpDialog>;
}
