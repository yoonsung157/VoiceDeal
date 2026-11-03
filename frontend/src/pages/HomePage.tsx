import type { ReactNode } from 'react';
import { ROUTE_HREF } from '../app/routes';
import { RankingSection } from '../features/ranking/RankingSection';

const GAMES = [
  { key: 'baccarat', name: '바카라', en: 'BACCARAT', desc: '플레이어·뱅커·타이 중 하나에 걸고 9에 가까운 쪽을 맞혀요.', meta: '8덱 슈 · 플레이어 2.00x · 뱅커 1.95x · 타이 9.00x', href: ROUTE_HREF.baccarat },
  { key: 'blackjack', name: '블랙잭', en: 'BLACKJACK', desc: '딜러보다 21에 가깝게. 히트·스탠드·더블·스플릿·보험을 말하거나 눌러서 진행해요.', meta: '6덱 · 블랙잭 3:2 · 딜러 소프트 17 히트', href: ROUTE_HREF.blackjack },
  { key: 'poker', name: '세븐 포커', en: 'SEVEN POKER', desc: '2~4명이 한 방에서 함께해요. 초이스로 패를 고르고 삥·따당·하프로 승부해요.', meta: '멀티플레이 · 앤티 100 · 팟 수수료 5%', href: ROUTE_HREF['seven-poker'] },
  { key: 'videopoker', name: '비디오 포커', en: 'VIDEO POKER', desc: '5장을 받고 남길 카드를 골라 한 번 바꿔요. 잭 이상 원페어부터 족보대로 받아요.', meta: 'Jacks or Better 8/5 · 로열 ×250 · “1번 3번 남기고 바꿔”', href: ROUTE_HREF['video-poker'] },
  { key: 'slot', name: '슬롯', en: 'SLOT', desc: '3릴 5줄 슬롯. 같은 그림 3개를 한 줄에 맞추고, 너구리는 모든 그림을 대신해요.', meta: '환수율 약 96% · 너구리 3개 ×200 · “천 칩 스핀”', href: ROUTE_HREF.slot },
  { key: 'roulette', name: '룰렛', en: 'ROULETTE', desc: '유럽식 0 하나 휠. 숫자·색·홀짝·다즌·열에 나눠 걸고 휠이 멈출 칸을 맞혀요.', meta: '숫자 ×36 · 빨강·검정 ×2 · “빨강에 천, 17번에 오백”', href: ROUTE_HREF.roulette },
  { key: 'dragontiger', name: '드래곤 타이거', en: 'DRAGON TIGER', desc: '드래곤과 타이거에 카드를 한 장씩. 더 높은 쪽을 맞히고, 타이·같은 무늬 타이에도 걸 수 있어요.', meta: '드래곤·타이거 1:1 · 타이 8:1 · “드래곤 천 걸고 시작”', href: ROUTE_HREF['dragon-tiger'] },
  { key: 'sicbo', name: '다이사이', en: 'SIC BO', desc: '주사위 3개의 눈과 합계를 맞혀요. 대·소·합계·트리플 등 여러 자리에 함께 걸 수 있어요.', meta: '대/소 1:1 · 특정 트리플 180:1 · “대 천 걸고 굴려”', href: ROUTE_HREF['sic-bo'] },
  { key: 'holdem', name: '텍사스 홀덤', en: "TEXAS HOLD'EM", desc: '2~6명이 한 방에서 겨루는 노리밋 홀덤. 내 카드 2장과 보드 5장으로 최고의 패를 만들어요.', meta: '멀티플레이 · 블라인드 50/100 · 팟 수수료 5%', href: ROUTE_HREF.holdem },
  { key: 'hilo', name: '하이로우', en: 'HI-LO', desc: '세븐 포커에 선언을 더했어요. 마지막에 하이·로우·스윙을 고르고 팟을 반씩 나눠요.', meta: '멀티플레이 · 앤티 100 · 하이/로우 반반 · 팟 수수료 5%', href: ROUTE_HREF.hilo },
  { key: 'ultimateholdem', name: '얼티밋 홀덤', en: "ULTIMATE HOLD'EM", desc: '딜러와 1대1 텍사스 홀덤. 카드를 볼수록 플레이 배수가 줄어요: 프리플롭 4·3배, 플롭 2배, 리버 1배.', meta: '블라인드 로열 500:1 · 트립스 · “앤티 오백 걸고 시작”', href: ROUTE_HREF['ultimate-holdem'] },
  { key: 'raccoonhunt', name: '너구리 찾기', en: 'RACCOON HUNT', desc: '땅굴로 이어진 동굴 3개. 너구리가 숨었다가 어느 동굴에서 나올지 맞혀요.', meta: '맞히면 2.9배 · 확률 1/3 · “가운데 동굴 천 걸고 시작”', href: ROUTE_HREF['raccoon-hunt'] },
];

/** 로비에서 한 줄씩 보여 줄 분류. 한 줄이 화면보다 길면 옆으로 넘겨 본다. 다른 사람과 함께하는 게임은 멀티플레이 줄에 모은다. */
const GROUPS = [
  { key: 'card', title: '카드 게임', en: 'CARD', games: ['baccarat', 'blackjack', 'videopoker', 'dragontiger', 'ultimateholdem'] },
  { key: 'table', title: '머신·테이블 게임', en: 'MACHINE & TABLE', games: ['slot', 'roulette', 'sicbo', 'raccoonhunt'] },
  { key: 'multi', title: '멀티플레이', en: 'MULTIPLAYER', games: ['poker', 'holdem', 'hilo'] },
];

/** 마우스로도 줄을 잡아 끌어 넘길 수 있게 한다(터치는 브라우저 기본 스크롤). 끌었으면 카드 클릭을 막는다. */
function dragScroll(row: HTMLDivElement | null) {
  if (!row || row.dataset.drag) return;
  row.dataset.drag = 'on';
  let startX = 0, startLeft = 0, moved = false, down = false;
  row.addEventListener('pointerdown', (event) => {
    if (event.pointerType !== 'mouse' || event.button !== 0) return;
    down = true; moved = false; startX = event.clientX; startLeft = row.scrollLeft;
  });
  row.addEventListener('pointermove', (event) => {
    if (!down) return;
    const dx = event.clientX - startX;
    if (!moved && Math.abs(dx) > 5) { moved = true; row.classList.add('dragging'); row.setPointerCapture(event.pointerId); }
    if (moved) row.scrollLeft = startLeft - dx;
  });
  const end = () => { down = false; row.classList.remove('dragging'); };
  row.addEventListener('pointerup', end);
  row.addEventListener('pointercancel', end);
  row.addEventListener('click', (event) => { if (moved) { event.preventDefault(); event.stopPropagation(); moved = false; } }, true);
  row.addEventListener('dragstart', (event) => event.preventDefault());
}

const STEPS = [
  { title: '누르고 말하기', text: '버튼을 누른 채로 “뱅커에 오백 칩”처럼 말하고 손을 떼요.' },
  { title: '선택 확인', text: '알아들은 대상과 금액이 베팅 선택에 바로 표시돼요. 칩은 아직 그대로예요.' },
  { title: '확인 후 시작', text: '“걸고 시작”이라고 말해도 확인 버튼을 눌러야 게임이 시작돼요.' },
];

/** account는 로그인하지 않았을 때 보여 줄 로그인·가입 영역이다(로그인하면 없음). 계정 관리는 마이페이지에 있다. */
export function HomePage({ account }: { account?: ReactNode }) {
  // 넓은 화면(PC)에서는 칩 랭킹을 오른쪽에 고정한 네모 칸으로 두고, 좁은 화면은 게임 아래 차례대로 둔다(styles.css .lobby-layout).
  return <div className="lobby-layout">
    {account}

    <section className="lobby-section" aria-labelledby="games-title">
      <p className="eyebrow">GAMES</p>
      <h2 id="games-title">게임 고르기</h2>
      {GROUPS.map((group) => <div key={group.key} className="game-group" role="group" aria-labelledby={`games-${group.key}`}>
        <h3 className="game-group-title" id={`games-${group.key}`}>{group.title} <span>{group.en} · {group.games.length}</span></h3>
        <div className="game-row" ref={dragScroll}>
          {GAMES.filter((game) => group.games.includes(game.key)).map((game) => {
            const body = <>
              <p className="game-en">{game.en}</p>
              <h3>{game.name}</h3>
              <p>{game.desc}</p>
              <p className="game-meta">{game.meta}</p>
              {game.href && <span className="game-cta">플레이 →</span>}
            </>;
            return game.href
              ? <a key={game.key} className={`game-card game-${game.key}`} href={game.href}>{body}</a>
              : <div key={game.key} className={`game-card game-${game.key} soon`} aria-disabled="true">{body}</div>;
          })}
        </div>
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
