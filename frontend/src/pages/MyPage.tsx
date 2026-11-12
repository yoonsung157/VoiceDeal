import { ROUTE_HREF } from '../app/routes';
import { AccountPanel } from '../features/auth/AccountPanel';
import { useSession } from '../features/auth/session';
import { InquiryPanel } from '../features/inquiry/InquiryPanel';

/** 닉네임·비밀번호 변경, 로그아웃, 탈퇴와 문의하기를 모은 마이페이지. 로그인한 화면에서만 연다. */
export function MyPage() {
  const { me, update, signedOut } = useSession();
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    {/* 넓은 화면은 계정과 문의를 나란히 둔다(왼쪽 절반만 쓰던 배치, 2026-11-12 화면 점검 ⑩). */}
    <div className="my-page">
      <AccountPanel key={me.id} me={me} onChange={update} onSignedOut={signedOut} />
      <InquiryPanel key={`inquiry-${me.id}`} />
    </div>
  </>;
}
