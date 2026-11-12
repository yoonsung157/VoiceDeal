import { expect, it, vi } from 'vitest';
import { performNav } from './navigate';

it('이동 명령은 화면을 옮기고 갈 곳을 알려 준다', async () => {
  const go = vi.fn();
  expect(await performNav({ kind: 'go', route: 'shop', label: '상점' }, { isAdmin: false, signedIn: true, go })).toEqual({ message: '상점으로 갈게요.', applied: true });
  expect(go).toHaveBeenCalledWith('#/shop');
});

it('관리자 화면은 관리자만 연다', async () => {
  const go = vi.fn();
  expect((await performNav({ kind: 'go', route: 'admin', label: '관리자' }, { isAdmin: false, signedIn: true, go })).applied).toBe(false);
  expect(go).not.toHaveBeenCalled();
  await performNav({ kind: 'go', route: 'admin', label: '관리자' }, { isAdmin: true, signedIn: true, go });
  expect(go).toHaveBeenCalledWith('#/admin');
});

it('잔액은 로그인했을 때만 읽고, 실패하면 다시 물어 달라고 한다', async () => {
  expect(await performNav({ kind: 'balance' }, { isAdmin: false, signedIn: true, balance: async () => 12500 })).toEqual({ message: '지금 잔액은 12,500칩이에요.', applied: true });
  expect((await performNav({ kind: 'balance' }, { isAdmin: false, signedIn: false, balance: async () => 1 })).applied).toBe(false);
  expect((await performNav({ kind: 'balance' }, { isAdmin: false, signedIn: true, balance: () => Promise.reject(new Error('down')) })).message).toMatch(/불러오지 못했어요/);
});
