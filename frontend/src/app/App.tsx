import { Suspense, lazy, useEffect, useMemo, useState } from 'react';
import { checkHealth } from '../shared/api/health';
import { onServerBack, onServerDown } from '../shared/api/serverBack';
import { AuthPanel } from '../features/auth/AuthPanel';
import { SessionContext } from '../features/auth/session';
import type { Session } from '../features/auth/session';
import { useAuth } from '../features/auth/useAuth';
import { WalletBadge } from '../features/auth/WalletBadge';
import { ReportButton } from '../features/report/ReportDialog';
import { InboxButton } from '../features/messages/InboxButton';
import { HomePage } from '../pages/HomePage';
import { GameChat } from '../features/chat/GameChat';
import { chatChannel } from '../features/chat/api';
import { GAMES } from '../features/lobby/games';
import { ROUTE_HREF, useHash, useRoute } from './routes';
import { FriendPulse } from '../features/friends/FriendPulse';
import { NoticeBar } from '../features/notice/NoticeBar';
import { NameTag } from '../shared/ui/NameTag';
import { SettingsButton } from '../shared/ui/SettingsButton';
import { VoiceNav } from '../features/voice/VoiceNav';
import { sound } from '../shared/sound/engine';
import { musicFor } from '../shared/sound/music';
import { Tutorial, clearTutorialPending, isTutorialPending } from '../features/onboarding/Tutorial';

// 로비 말고 다른 화면은 들어갈 때 내려받는다. 첫 접속에 열세 게임과 관리자 화면을 한꺼번에 받지 않게 한다.
/** 화면 파일을 내려받는 동안: 글자를 띄웠다 지우지 않고 화면 높이만큼 빈 자리를 지켜, 아래(채팅·바닥 링크)가 위아래로 튀지 않게 한다. */
function PageLoading() {
  return <div className="page-loading" role="status" aria-label="화면 불러오는 중" />;
}

const AdminPage = lazy(() => import('../pages/AdminPage').then((m) => ({ default: m.AdminPage })));
const BaccaratPage = lazy(() => import('../pages/BaccaratPage').then((m) => ({ default: m.BaccaratPage })));
const BlackjackPage = lazy(() => import('../pages/BlackjackPage').then((m) => ({ default: m.BlackjackPage })));
const MyPage = lazy(() => import('../pages/MyPage').then((m) => ({ default: m.MyPage })));
const SevenPokerPage = lazy(() => import('../pages/SevenPokerPage').then((m) => ({ default: m.SevenPokerPage })));
const ShopPage = lazy(() => import('../pages/ShopPage').then((m) => ({ default: m.ShopPage })));
const RoulettePage = lazy(() => import('../pages/RoulettePage').then((m) => ({ default: m.RoulettePage })));
const VideoPokerPage = lazy(() => import('../pages/VideoPokerPage').then((m) => ({ default: m.VideoPokerPage })));
const SicBoPage = lazy(() => import('../pages/SicBoPage').then((m) => ({ default: m.SicBoPage })));
const DragonTigerPage = lazy(() => import('../pages/DragonTigerPage').then((m) => ({ default: m.DragonTigerPage })));
const CrashPage = lazy(() => import('../pages/CrashPage').then((m) => ({ default: m.CrashPage })));
const RaccoonRacePage = lazy(() => import('../pages/RaccoonRacePage').then((m) => ({ default: m.RaccoonRacePage })));
const BaccaratSqueezePage = lazy(() => import('../pages/BaccaratSqueezePage').then((m) => ({ default: m.BaccaratSqueezePage })));
const DragonTigerSqueezePage = lazy(() => import('../pages/DragonTigerSqueezePage').then((m) => ({ default: m.DragonTigerSqueezePage })));
const RaccoonHuntPage = lazy(() => import('../pages/RaccoonHuntPage').then((m) => ({ default: m.RaccoonHuntPage })));
const UltimateHoldemPage = lazy(() => import('../pages/UltimateHoldemPage').then((m) => ({ default: m.UltimateHoldemPage })));
const HoldemPage = lazy(() => import('../pages/HoldemPage').then((m) => ({ default: m.HoldemPage })));
const HiLoPage = lazy(() => import('../pages/HiLoPage').then((m) => ({ default: m.HiLoPage })));
const SlotPage = lazy(() => import('../pages/SlotPage').then((m) => ({ default: m.SlotPage })));
const FriendsPage = lazy(() => import('../pages/FriendsPage').then((m) => ({ default: m.FriendsPage })));
const VoiceLabPage = lazy(() => import('../pages/VoiceLabPage').then((m) => ({ default: m.VoiceLabPage })));

export function App() {
  const route = useRoute();
  const hash = useHash();
  const [status, setStatus] = useState('서버 연결 확인 중');
  const { state: auth, signedIn, signedOut } = useAuth();
  // 첫 로그인 확인이 서버를 다시 찾는 동안에는 상단 표시도 그에 맞추고, 확인이 끝나면 서버 상태를 한 번 더 읽는다.
  const authPending = auth.status === 'loading' || auth.status === 'reconnecting';
  useEffect(() => {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 5000);
    let active = true;
    checkHealth(controller.signal)
      .then((ok) => { if (active) setStatus(ok ? '서버 연결됨' : '서버 상태 확인 필요'); })
      .catch(() => { if (active) setStatus('서버에 연결할 수 없습니다'); })
      .finally(() => clearTimeout(timeout));
    return () => { active = false; clearTimeout(timeout); controller.abort(); };
  }, [authPending]);
  // 화면을 쓰다가 요청이 연결 실패·5xx로 끝나 서버 확인이 응답을 못 받으면 상단도 바꾸고, 돌아오면 새로고침 없이 되돌린다.
  useEffect(() => {
    const stopDown = onServerDown(() => setStatus('서버에 다시 연결하는 중'));
    const stopBack = onServerBack(() => setStatus('서버 연결됨'));
    return () => { stopDown(); stopBack(); };
  }, []);
  const shownStatus = auth.status === 'reconnecting' ? '서버에 다시 연결하는 중' : status;
  const me = auth.status === 'authenticated' ? auth.me : null;
  // 가입 직후(가입 화면이 표시해 둔 회원)에만 튜토리얼을 연다. 닫으면 표시를 지워 다시 뜨지 않는다.
  const [tutorialOpen, setTutorialOpen] = useState(false);
  const meId = me?.id;
  useEffect(() => { setTutorialOpen(meId !== undefined && isTutorialPending(meId)); }, [meId]);
  const closeTutorial = () => { clearTutorialPending(); setTutorialOpen(false); };
  const session = useMemo<Session | null>(() => me && { me, update: signedIn, signedOut }, [me, signedIn, signedOut]);

  // 게임은 칩이 오가므로 로그인해야 연다. 음성 시험실은 칩을 쓰지 않아 로그인 없이 연다.
  const gate = auth.status === 'loading' ? <p className="status">로그인 상태 확인 중</p>
    : auth.status === 'reconnecting' ? <p className="status" role="status">서버에 다시 연결하는 중이에요. 잠시만 기다려 주세요.</p>
    : auth.status === 'error' ? <p className="message" role="alert">{auth.message}</p>
    : <AuthPanel onAuthenticated={signedIn} />;
  const page = route === 'voice-lab' ? <VoiceLabPage />
    : route === 'home' ? <HomePage account={session ? undefined : gate} />
    : !session ? <><a className="back-link" href={ROUTE_HREF.home}>← 로비</a>{gate}</>
    : route === 'my' ? <MyPage />
    : route === 'shop' ? <ShopPage />
    : route === 'friends' ? <FriendsPage />
    : route === 'admin' ? (me?.role === 'ADMIN' ? <AdminPage /> : <p className="message" role="alert">관리자 권한이 필요합니다. <a href={ROUTE_HREF.home}>로비로 돌아가기</a></p>)
    : route === 'baccarat' ? <BaccaratPage /> : route === 'blackjack' ? <BlackjackPage /> : route === 'slot' ? <SlotPage /> : route === 'roulette' ? <RoulettePage /> : route === 'sic-bo' ? <SicBoPage /> : route === 'dragon-tiger' ? <DragonTigerPage /> : route === 'raccoon-hunt' ? <RaccoonHuntPage /> : route === 'ultimate-holdem' ? <UltimateHoldemPage /> : route === 'holdem' ? <HoldemPage /> : route === 'hilo' ? <HiLoPage /> : route === 'crash' ? <CrashPage /> : route === 'raccoon-race' ? <RaccoonRacePage /> : route === 'baccarat-squeeze' ? <BaccaratSqueezePage /> : route === 'dragon-tiger-squeeze' ? <DragonTigerSqueezePage /> : route === 'video-poker' ? <VideoPokerPage /> : <SevenPokerPage />;

  const chat = chatChannel(route, hash);
  // 화면마다 배경음 테마를 바꾼다(소리 설정에서 배경음을 켠 경우에만 들림).
  useEffect(() => { sound.setMusic(musicFor(route)); }, [route]);

  // 상점에서 착용한 카드 뒷면·딜러·테이블 바닥은 이 속성에 맞춘 CSS 변수로 모든 게임 화면에 적용된다.
  return <main data-card-back={me?.cardBack} data-dealer={me?.dealer} data-table-felt={me?.tableFelt}>
    {/* 관리자가 올린 공지(점검 예고 등). 로그인 전에도 보인다. */}
    <NoticeBar />
    <header className="topbar">
      <a className="brand" href={ROUTE_HREF.home}>VOICEDEAL</a>
      <div className="topbar-side">
        <p role="status" className="status" title={shownStatus}><span className={`dot${shownStatus === '서버 연결됨' ? ' ok' : ''}`} aria-hidden="true" /><span className="status-text">{shownStatus}</span></p>
        {me?.role === 'ADMIN' && <a className="topbar-link" href={ROUTE_HREF.admin}>관리자</a>}
        {me && <a className="topbar-link" href={ROUTE_HREF.shop}>상점</a>}
        {me && <FriendPulse userId={me.id} />}
        {me && <a className="topbar-link who" href={ROUTE_HREF.my} title="마이페이지"><NameTag name={me.nickname} frame={me.nameFrame} color={me.nameColor} /></a>}
        {/* 어느 화면에서나 쓰는 음성: 화면 이동·잔액. 설정 "음성 계속 켜두기"면 누르지 않아도 듣는다. */}
        <VoiceNav isAdmin={me?.role === 'ADMIN'} signedIn={Boolean(me)} />
        <SettingsButton onTutorial={me ? () => setTutorialOpen(true) : undefined} />
        {me && <InboxButton userId={me.id} />}
        {me && <WalletBadge userId={me.id} />}
      </div>
    </header>
    <SessionContext.Provider value={session}><Suspense fallback={<PageLoading />}>{page}</Suspense></SessionContext.Provider>
    {/* 게임 화면마다 왼쪽에 붙는 채팅. 방이 있는 게임은 방마다 따로다. */}
    {session && chat && <GameChat key={chat} channel={chat} title={GAMES.find((g) => g.href === ROUTE_HREF[route])?.name ?? '게임'} />}
    {/* 모든 화면 맨 아래의 오류 신고. 누가 남겼는지 알아야 해서 로그인한 회원만 쓴다. */}
    {me && <footer className="app-footer"><ReportButton /></footer>}
    {me && <Tutorial open={tutorialOpen} onClose={closeTutorial} />}
  </main>;
}
