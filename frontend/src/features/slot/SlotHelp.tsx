import { HelpDialog } from '../../shared/ui/HelpDialog';
import { PAYTABLE } from './paytable';

export function SlotHelp() {
  return <HelpDialog title="슬롯 도움말">
    <h3>목표</h3>
    <p>릴 3개를 돌려 3×3 칸에 멈춘 그림으로 당첨 줄을 맞혀요. 한 줄의 세 칸이 같은 그림이면 당첨이에요.</p>
    <ul>
      <li>줄은 5개예요: 위·가운데·아래 가로줄과 ↘·↗ 대각선.</li>
      <li>🦝 너구리는 모든 그림을 대신해요(와일드). 너구리 3개면 너구리 배당을 받아요.</li>
    </ul>

    <h3>배당 (원금 포함, 한 줄 금액 기준)</h3>
    <table>
      <thead><tr><th>그림</th><th>한 줄 배당</th></tr></thead>
      <tbody>{PAYTABLE.map(([symbol, info]) => <tr key={symbol}><td>{info.face} {info.name}</td><td>× {info.pay}</td></tr>)}</tbody>
    </table>
    <ul>
      <li>한 줄 금액은 스핀 금액 ÷ 5예요. 여러 줄이 맞으면 배당을 모두 더해요.</li>
      <li>예: 1,000칩 스핀에서 레몬 한 줄 → 200 × 10 = 2,000칩. 체리 한 줄은 스핀 금액을 그대로 돌려받아요.</li>
      <li>환수율은 약 96%이고, 프리 스핀·보너스는 없어요.</li>
    </ul>

    <h3>스핀하기</h3>
    <ul>
      <li>금액 버튼이나 −/+로 100칩 단위, 100칩 이상(최대 없음, 잔액까지) 정하고 스핀해요.</li>
      <li>스핀하면 차감·결과·정산이 한 번에 끝나요. 세븐 포커 방에 앉아 있는 동안에는 스핀할 수 없어요.</li>
    </ul>

    <h3>음성으로 하기</h3>
    <ul>
      <li>VOICE SPIN 버튼을 누른 채 말하고 손을 떼요: “천”(금액만 말해도 바로 스핀), “오백으로 돌려”, “스핀”.</li>
      <li>알아들은 금액이 바로 표시되고, 스핀은 확인 버튼을 눌러야 진행돼요.</li>
    </ul>
  </HelpDialog>;
}
