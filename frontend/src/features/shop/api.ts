import { call, isNumber, isObject, json } from '../../shared/api/client';

export type ItemKind = 'CARD_BACK' | 'DEALER' | 'AVATAR' | 'NAME_FRAME' | 'TABLE_FELT' | 'NAME_COLOR';
export interface ShopItem { id: string; kind: ItemKind; name: string; price: number; owned: boolean }
export interface Shop { items: ShopItem[]; cardBack: string; dealer: string; avatar: string; nameFrame: string; nameColor: string; tableFelt: string; balance: number }
export interface BuyResult { requestId: string; itemId: string; price: number; balanceAfter: number }

export const isShopItem = (v: unknown): v is ShopItem => isObject(v) && typeof v.id === 'string'
  && (v.kind === 'CARD_BACK' || v.kind === 'DEALER' || v.kind === 'AVATAR' || v.kind === 'NAME_FRAME' || v.kind === 'TABLE_FELT' || v.kind === 'NAME_COLOR') && typeof v.name === 'string' && isNumber(v.price) && typeof v.owned === 'boolean';
export const isShop = (v: unknown): v is Shop => isObject(v) && Array.isArray(v.items) && v.items.every(isShopItem)
  && typeof v.cardBack === 'string' && typeof v.dealer === 'string' && typeof v.avatar === 'string' && typeof v.nameFrame === 'string' && typeof v.nameColor === 'string' && typeof v.tableFelt === 'string' && isNumber(v.balance);
const isBuyResult = (v: unknown): v is BuyResult => isObject(v) && typeof v.requestId === 'string' && typeof v.itemId === 'string'
  && isNumber(v.price) && isNumber(v.balanceAfter);

export const getShop = (signal?: AbortSignal) => call('/api/shop', { signal }, isShop);
export const buyItem = (itemId: string, requestId: string) =>
  call(`/api/shop/${encodeURIComponent(itemId)}/buy`, json('POST', { requestId }, AbortSignal.timeout(15000)), isBuyResult);
export const equipItem = (itemId: string) => call('/api/shop/equip', json('POST', { itemId }, AbortSignal.timeout(15000)), isShop);

/** 착용한 상품이 바뀌면 화면 전체(카드 뒷면·딜러·닉네임 테두리·닉네임 색깔·테이블 바닥)에 바로 반영하도록 로그인 정보에 옮긴다. */
export const withEquipped = <T extends object>(me: T, shop: Shop) => ({ ...me, cardBack: shop.cardBack, dealer: shop.dealer, nameFrame: shop.nameFrame, nameColor: shop.nameColor, tableFelt: shop.tableFelt, balance: shop.balance });
