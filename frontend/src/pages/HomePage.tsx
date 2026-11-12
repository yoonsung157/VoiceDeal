import type { ReactNode } from 'react';
import { ROUTE_HREF } from '../app/routes';
import { GameTile } from '../features/lobby/GameTile';
import { GAMES, GROUPS } from '../features/lobby/games';
import { RecentGames } from '../features/lobby/RecentGames';
import { RankingSection } from '../features/ranking/RankingSection';

const STEPS = [
  { title: '누르고 말하기', text: '버튼을 누른 채로 “뱅커에 오백”처럼 말하고 손을 떼요.' },
  { title: '선택 확인', text: '알아들은 대상과 금액이 베팅 선택에 바로 표시돼요. 칩은 아직 그대로예요.' },
  { title: '확인 후 시작', text: '“걸고 시작”이라고 말해도 확인 버튼을 눌러야 게임이 시작돼요.' },
];

/** account는 로그인하지 않았을 때 보여 줄 로그인·가입 영역이다(로그인하면 없음). 계정 관리는 마이페이지에 있다. */
export function HomePage({ account }: { account?: ReactNode }) {
  // 넓은 화면(PC)에서는 칩 랭킹을 오른쪽에 고정한 네모 칸으로 두고, 좁은 화면은 게임 아래 차례대로 둔다(styles.css .lobby-layout).
  // 게임 칸은 이름만 담은 작은 칸을 여러 줄로 놓아 한 화면에 여러 개가 보이게 한다. 규칙 설명은 각 게임의 도움말에 있다.
  return <div className="lobby-layout">
    {account}

    <section className="lobby-section" aria-labelledby="games-title">
      <p className="eyebrow">GAMES</p>
      <h1 id="games-title">게임 고르기</h1>
      {!account && <RecentGames />}
      {GROUPS.map((group) => <div key={group.key} className="game-group" role="group" aria-labelledby={`games-${group.key}`}>
        <h3 className="game-group-title" id={`games-${group.key}`}>{group.title}</h3>
        <div className="game-grid">{GAMES.filter((game) => group.games.includes(game.key)).map((game) => <GameTile key={game.key} game={game} />)}</div>
      </div>)}
    </section>

    <RankingSection />

    <section className="lobby-section" aria-labelledby="voice-how-title">
      <p className="eyebrow">HOW TO VOICE BET</p>
      <h2 id="voice-how-title">음성으로 베팅하는 방법</h2>
      <ol className="steps">
        {STEPS.map((step, index) => <li key={step.title}><b className="step-no">{index + 1}</b><div><h3>{step.title}</h3><p>{step.text}</p></div></li>)}
      </ol>
      <p className="voice-help">“플레이어 말고 뱅커”처럼 헷갈리는 말은 실행하지 않아요. 음성이 안 되면 버튼으로 계속할 수 있어요.</p>
    </section>

    <p className="lobby-footer">실제 돈이 아닌 가상 칩으로만 즐겨요. <a href={ROUTE_HREF.shop}>상점에서 카드 뒷면·딜러 꾸미기 →</a> <a href={ROUTE_HREF['voice-lab']}>개발용 음성 인식 시험실 →</a></p>
  </div>;
}
