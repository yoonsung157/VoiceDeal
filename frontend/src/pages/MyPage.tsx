import { ROUTE_HREF } from '../app/routes';
import { AccountPanel } from '../features/auth/AccountPanel';
import { useSession } from '../features/auth/session';
import { InquiryPanel } from '../features/inquiry/InquiryPanel';
import { TutorialReplay } from '../features/onboarding/Tutorial';

/** 닉네임·비밀번호 변경, 로그아웃, 탈퇴와 문의하기를 모은 마이페이지. 로그인한 화면에서만 연다. */
export function MyPage() {
  const { me, update, signedOut } = useSession();
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <AccountPanel key={me.id} me={me} onChange={update} onSignedOut={signedOut} />
    <InquiryPanel key={`inquiry-${me.id}`} />
    <section className="lobby-section tutorial-replay" aria-label="처음 안내"><TutorialReplay /></section>
  </>;
}
