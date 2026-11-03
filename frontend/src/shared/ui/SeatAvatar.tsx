import { avatarArt } from './avatarArt';

/** 멀티플레이 자리에 그 회원이 착용한 상점 캐릭터를 보인다(옛 서버 응답처럼 값이 없으면 기본 캐릭터). */
export function SeatAvatar({ avatar }: { avatar?: string | null }) {
  const art = avatarArt(avatar);
  return <img className="seat-avatar" src={art.src} alt={art.alt} width="512" height="512" loading="lazy" />;
}
