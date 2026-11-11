import { afterEach, expect, it, vi } from 'vitest';
import { buyItem, isShop, withEquipped } from './api';
import type { Shop } from './api';
import { isMe } from '../auth/api';
import { parseRoute } from '../../app/routes';
afterEach(() => vi.unstubAllGlobals());

const shop: Shop = { items: [{ id: 'BACK_NEON', kind: 'CARD_BACK', name: '네온 그리드', price: 3000, owned: true }], cardBack: 'BACK_NEON', dealer: 'DEALER_CLASSIC', avatar: 'AVATAR_BEGGAR', nameFrame: 'FRAME_NEON', nameColor: 'COLOR_GOLD', tableFelt: 'FELT_GREEN', balance: 7000 };
it('상점 응답과 착용 상품이 든 로그인 정보를 받아들인다', () => {
  expect(isShop(shop)).toBe(true);
  expect(isShop({ ...shop, items: [{ id: 'X', kind: 'HAT', name: '?', price: 1, owned: false }] })).toBe(false);
  expect(isShop({ ...shop, items: [{ id: 'AVATAR_KING', kind: 'AVATAR', name: '왕 너구리', price: 200000, owned: false }] })).toBe(true);
  expect(isShop({ ...shop, avatar: undefined })).toBe(false);
  expect(isShop({ ...shop, items: [{ id: 'FRAME_GOLD', kind: 'NAME_FRAME', name: '금빛', price: 50000, owned: false }] })).toBe(true);
  expect(isShop({ ...shop, nameFrame: undefined })).toBe(false);
  expect(isShop({ ...shop, items: [{ id: 'FELT_MARBLE', kind: 'TABLE_FELT', name: '블랙 마블', price: 50000, owned: false }] })).toBe(true);
  expect(isShop({ ...shop, tableFelt: undefined })).toBe(false);
  expect(isShop({ ...shop, items: [{ id: 'COLOR_PINK', kind: 'NAME_COLOR', name: '핑크', price: 30000, owned: false }] })).toBe(true);
  expect(isShop({ ...shop, nameColor: undefined })).toBe(false);
  expect(isMe({ id: 1, loginId: 'a', nickname: 'b', balance: 1, nameColor: 'COLOR_GOLD' })).toBe(true);
  expect(isMe({ id: 1, loginId: 'a', nickname: 'b', balance: 1, nameColor: 5 })).toBe(false);
  expect(isMe({ id: 1, loginId: 'a', nickname: 'b', balance: 1, tableFelt: 'FELT_GREEN' })).toBe(true);
  expect(isMe({ id: 1, loginId: 'a', nickname: 'b', balance: 1, tableFelt: 2 })).toBe(false);
  expect(isMe({ id: 1, loginId: 'a', nickname: 'b', balance: 1, nameFrame: 'FRAME_GOLD' })).toBe(true);
  expect(isMe({ id: 1, loginId: 'a', nickname: 'b', balance: 1, nameFrame: 1 })).toBe(false);
  expect(isMe({ id: 1, loginId: 'a', nickname: 'b', balance: 1, cardBack: 'BACK_NEON', dealer: 'DEALER_MINT' })).toBe(true);
  expect(isMe({ id: 1, loginId: 'a', nickname: 'b', balance: 1 })).toBe(true);
  expect(isMe({ id: 1, loginId: 'a', nickname: 'b', balance: 1, cardBack: 3 })).toBe(false);
  expect(parseRoute('#/shop')).toBe('shop');
});
it('착용·잔액을 로그인 정보에 옮긴다', () => {
  expect(withEquipped({ id: 1, nickname: 'b', balance: 10000, cardBack: 'BACK_RACCOON' }, shop))
    .toEqual({ id: 1, nickname: 'b', balance: 7000, cardBack: 'BACK_NEON', dealer: 'DEALER_CLASSIC', nameFrame: 'FRAME_NEON', nameColor: 'COLOR_GOLD', tableFelt: 'FELT_GREEN' });
});
it('같은 구매 확인은 요청 ID를 바꾸지 않고 재전송한다', async () => {
  const fetcher = vi.fn().mockImplementation(async () => new Response(JSON.stringify({ requestId: 'r', itemId: 'BACK_NEON', price: 3000, balanceAfter: 7000 })));
  vi.stubGlobal('fetch', fetcher);
  await buyItem('BACK_NEON', 'r'); await buyItem('BACK_NEON', 'r');
  expect(fetcher.mock.calls[0][0]).toBe('/api/shop/BACK_NEON/buy');
  expect(fetcher.mock.calls[0][1].body).toBe(fetcher.mock.calls[1][1].body);
});
