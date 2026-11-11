import { useEffect, useState } from 'react';
import { ROUTE_HREF } from '../app/routes';
import { useSession } from '../features/auth/session';
import { buyItem, equipItem, getShop, withEquipped } from '../features/shop/api';
import type { ItemKind, Shop, ShopItem } from '../features/shop/api';
import { ApiError } from '../shared/api/client';
import { onServerBack } from '../shared/api/serverBack';
import { avatarArt } from '../shared/ui/avatarArt';
import { dealerArt } from '../shared/ui/dealerArt';
import { NameTag } from '../shared/ui/NameTag';
import { playSound } from '../shared/sound/engine';
import { browserStorage } from '../shared/storage';
import type { Storage } from '../shared/storage';

const chips = (value: number) => value.toLocaleString('ko-KR');
const COUNTS_KEY = 'voicedeal.shopCounts';
/** 불러오는 동안 분류마다 깔아 둘 빈 칸 수: 지난번에 본 상품 수(1~12), 처음이면 3. */
export function placeholderCounts(storage: Storage = browserStorage): Record<ItemKind, number> {
  let saved: Record<string, unknown> = {};
  try { const parsed: unknown = JSON.parse(storage.get(COUNTS_KEY) ?? '{}'); if (parsed && typeof parsed === 'object') saved = parsed as Record<string, unknown>; } catch { /* 처음 값 사용 */ }
  const pick = (kind: ItemKind) => { const n = saved[kind]; return typeof n === 'number' && Number.isInteger(n) && n >= 1 && n <= 12 ? n : 3; };
  return { CARD_BACK: pick('CARD_BACK'), DEALER: pick('DEALER'), AVATAR: pick('AVATAR'), NAME_FRAME: pick('NAME_FRAME') };
}
const sections: { kind: ItemKind; title: string; note: string }[] = [
  { kind: 'CARD_BACK', title: '카드 뒷면 무늬', note: '바카라·블랙잭·세븐 포커·비디오 포커·드래곤 타이거의 카드 뒷면에 보여요.' },
  { kind: 'DEALER', title: '딜러 캐릭터', note: '바카라·블랙잭 테이블의 딜러로 나와요.' },
  { kind: 'AVATAR', title: '내 캐릭터', note: '세븐 포커·텍사스 홀덤·하이로우에서 내 자리에 나오고, 같은 테이블 사람들도 봐요.' },
  { kind: 'NAME_FRAME', title: '닉네임 테두리', note: '상단 닉네임, 멀티 자리, 채팅, 크래시 참가자, 로비 랭킹에서 내 닉네임에 둘러지고 다른 사람들도 봐요.' },
];

/** 상품 미리보기. 착용 상태와 같은 data 속성을 써서 게임 화면과 똑같이 보인다. */
function Preview({ item, nickname }: { item: ShopItem; nickname: string }) {
  if (item.kind === 'NAME_FRAME') return <div className="shop-preview"><NameTag name={nickname} frame={item.id} /></div>;
  if (item.kind === 'AVATAR') return <div className="shop-preview"><img className="avatar-image" src={avatarArt(item.id).src} alt="" width="512" height="512" /></div>;
  return item.kind === 'CARD_BACK'
    ? <div className="shop-preview" data-card-back={item.id}><div className="card back" aria-hidden="true" /><div className="card back" aria-hidden="true" /></div>
    : <div className="shop-preview" data-dealer={item.id}><img className="dealer-image" src={dealerArt(item.id).src} alt="" width="640" height="640" /></div>;
}

/**
 * 상점: 칩으로 사서 영구 소장하고 종류마다 하나를 착용한다. 사기는 한 번 더 확인하고,
 * 응답이 불명확하면 같은 요청 ID로만 다시 보낸다.
 */
export function ShopPage() {
  const { me, update, signedOut } = useSession();
  const [shop, setShop] = useState<Shop>();
  const [confirm, setConfirm] = useState<string>();
  const [pending, setPending] = useState(false);
  const [uncertain, setUncertain] = useState<{ itemId: string; requestId: string }>();
  const [message, setMessage] = useState<{ text: string; ok: boolean }>();
  const [slots] = useState(() => placeholderCounts());
  useEffect(() => {
    if (!shop) return;
    const counts = Object.fromEntries(sections.map(({ kind }) => [kind, shop.items.filter((item) => item.kind === kind).length]));
    browserStorage.set(COUNTS_KEY, JSON.stringify(counts));
  }, [shop]);

  const [attempt, setAttempt] = useState(0);
  const [loadFailed, setLoadFailed] = useState(false);
  useEffect(() => {
    const controller = new AbortController(); let active = true;
    getShop(controller.signal).then((result) => {
      if (!active) return;
      setShop(result);
      setLoadFailed(false);
      // 다시 불러와 성공했으면 앞서 띄운 "불러오지 못했어요"를 지운다.
      if (attempt > 0) setMessage(undefined);
    })
      .catch((error: unknown) => {
        if (!active) return;
        if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
        setLoadFailed(true);
        setMessage({ text: error instanceof Error ? error.message : '상점을 불러오지 못했어요.', ok: false });
      });
    return () => { active = false; controller.abort(); };
  }, [signedOut, attempt]);
  // 배포·재시작 중이라 못 불러왔으면 서버가 돌아올 때 다시 부른다.
  useEffect(() => loadFailed ? onServerBack(() => setAttempt((n) => n + 1)) : undefined, [loadFailed]);

  const fail = (error: unknown) => {
    if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
    setMessage({ text: error instanceof Error ? error.message : '처리에 실패했어요.', ok: false });
  };
  const buy = async (itemId: string, requestId: string) => {
    if (pending) return;
    setPending(true); setMessage(undefined);
    try {
      const result = await buyItem(itemId, requestId);
      playSound('purchase');
      setUncertain(undefined); setConfirm(undefined);
      const fresh = await getShop();
      setShop(fresh); update(withEquipped(me, fresh));
      setMessage({ text: `샀어요. ${chips(result.price)}칩을 냈고 잔액은 ${chips(result.balanceAfter)}칩이에요. 착용을 눌러 바꿔 보세요.`, ok: true });
    } catch (error) {
      if (error instanceof ApiError) { setUncertain(undefined); setConfirm(undefined); fail(error); }
      else { setUncertain({ itemId, requestId }); setMessage({ text: '구매 결과를 아직 확인하지 못했어요. 같은 요청 확인·재시도를 눌러 주세요(두 번 결제되지 않아요).', ok: false }); }
    } finally { setPending(false); }
  };
  const equip = async (itemId: string) => {
    if (pending) return;
    setPending(true); setMessage(undefined);
    try {
      const fresh = await equipItem(itemId);
      playSound('equip');
      setShop(fresh); update(withEquipped(me, fresh));
    } catch (error) { fail(error); }
    finally { setPending(false); }
  };

  const locked = pending || Boolean(uncertain);
  const equipped = (item: ShopItem) => shop && { CARD_BACK: shop.cardBack, DEALER: shop.dealer, AVATAR: shop.avatar, NAME_FRAME: shop.nameFrame }[item.kind] === item.id;
  return <div className="shop-page">
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <div className="shop-heading"><div><p className="eyebrow">SHOP</p><h1>상점</h1></div>
      <p className="shop-balance">{shop ? `보유 ${chips(shop.balance)}칩` : ' '}</p></div>
    <p className="admin-note">칩으로 사면 계속 가지고 있어요. 카드 뒷면·딜러는 내 화면에만, 내 캐릭터와 닉네임 테두리는 다른 사람들에게도 보여요. 게임이 진행 중이거나 포커 자리에 앉아 있으면 살 수 없어요.</p>
    {message && <p role={message.ok ? 'status' : 'alert'} className={message.ok ? 'notice' : 'message'}>{message.text}</p>}
    {uncertain && <button type="button" className="primary" disabled={pending} onClick={() => void buy(uncertain.itemId, uncertain.requestId)}>같은 요청 확인·재시도</button>}
    {/* 분류 제목·설명은 고정이라 먼저 그리고, 상품 칸만 불러오는 동안 같은 크기의 빈 칸으로 둔다. 못 불러오면 위 안내만 남는다. */}
    {(shop || !message) && sections.map((section) => <section key={section.kind} className="shop-section" aria-labelledby={`shop-${section.kind}`} aria-busy={!shop}>
      <h2 id={`shop-${section.kind}`}>{section.title}</h2>
      <p className="admin-note">{section.note}</p>
      {!shop ? <ul className="shop-grid" aria-hidden="true">{Array.from({ length: slots[section.kind] }, (_, i) => <li key={i} className="placeholder-row">
        <div className="shop-preview" /><p className="shop-name"><strong>&nbsp;</strong><span>&nbsp;</span></p><button type="button" className="primary" tabIndex={-1} disabled>&nbsp;</button>
      </li>)}</ul>
      : <ul className="shop-grid">{shop.items.filter((item) => item.kind === section.kind).map((item) => <li key={item.id} className={equipped(item) ? 'equipped' : undefined}>
        <Preview item={item} nickname={me.nickname} />
        <p className="shop-name"><strong>{item.name}</strong><span>{item.price ? `${chips(item.price)}칩` : '기본'}</span></p>
        {equipped(item) ? <p className="badge">착용 중</p>
          : item.owned ? <button type="button" className="cancel" disabled={locked} onClick={() => void equip(item.id)}>착용</button>
          : confirm === item.id ? <div className="shop-confirm">
              <p>{chips(item.price)}칩으로 살까요?</p>
              <button type="button" className="primary" disabled={locked} onClick={() => void buy(item.id, crypto.randomUUID())}>사기</button>
              <button type="button" className="cancel" disabled={pending} onClick={() => setConfirm(undefined)}>취소</button>
            </div>
          : <button type="button" className="primary" disabled={locked || shop.balance < item.price} onClick={() => { setConfirm(item.id); setMessage(undefined); }}>
              {shop.balance < item.price ? '칩이 부족해요' : `${chips(item.price)}칩에 사기`}</button>}
      </li>)}</ul>}
    </section>)}
  </div>;
}
