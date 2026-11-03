import { afterEach, expect, it, vi } from 'vitest';
import { balanceError, changeBalance, isBalanceResult, isMember, statusReasonError } from './api';
import { parseRoute } from '../../app/routes';
afterEach(() => vi.unstubAllGlobals());
it.each(['-1','1.5','1e3','','1000000000001','Infinity'])('거절할 잔액: %s', (value) => expect(balanceError(value,'게임 오류 보상')).toBeDefined());
it.each(['0','12555','1000000000000'])('정수 잔액: %s', (value) => expect(balanceError(value,'게임 오류 보상')).toBeUndefined());
it('변경 사유와 응답 구조를 검사한다', () => {
  expect(balanceError('100','짧음')).toBeDefined();
  expect(isMember({id:1,login_id:'test',nickname:'회원',chip_balance:100,status:'ACTIVE',role:'USER',created_at:'today'})).toBe(true);
  expect(isMember({password_hash:'secret'})).toBe(false);
  expect(isBalanceResult({balanceAfter:10})).toBe(false);
  expect(parseRoute('#/admin')).toBe('admin');
});
it('동일 요청 확인은 UUID와 본문을 바꾸지 않고 재전송한다', async () => {
  const command={requestId:'saved-request',expectedBalance:10000,balance:20000,reason:'게임 오류 보상'};
  const response={...command,userId:2,balanceBefore:10000,balanceAfter:20000,delta:10000};
  const fetcher=vi.fn().mockImplementation(async () => new Response(JSON.stringify(response)));
  vi.stubGlobal('fetch',fetcher);
  await changeBalance(2,command); await changeBalance(2,command);
  expect(fetcher.mock.calls[0][1].body).toBe(fetcher.mock.calls[1][1].body);
  expect(fetcher.mock.calls[0][0]).toBe('/api/admin/users/2/balance');
});

it('정지·탈퇴 사유는 5~300자다', () => {
  expect(statusReasonError('짧음')).toBeDefined();
  expect(statusReasonError('가'.repeat(301))).toBeDefined();
  expect(statusReasonError('도배 신고 확인')).toBeUndefined();
});
