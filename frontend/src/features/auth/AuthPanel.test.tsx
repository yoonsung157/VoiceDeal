// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';

const me = { id: 42, loginId: 'newbie', nickname: '새내기' };
vi.mock('./api', () => ({ signUp: vi.fn(async () => me), logIn: vi.fn(async () => me) }));

import { AuthPanel } from './AuthPanel';
import { isTutorialPending, clearTutorialPending } from '../onboarding/Tutorial';

afterEach(() => { cleanup(); clearTutorialPending(); });

function fill(label: string, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
}

it('회원가입에 성공하면 튜토리얼 표시를 남긴다', async () => {
  const onAuthenticated = vi.fn();
  render(<AuthPanel onAuthenticated={onAuthenticated} />);
  fireEvent.click(screen.getByRole('tab', { name: '회원가입' }));
  fill('아이디', 'newbie'); fill('비밀번호', 'password1'); fill('닉네임', '새내기');
  fireEvent.click(screen.getByRole('button', { name: '가입하고 시작하기' }));
  await waitFor(() => expect(onAuthenticated).toHaveBeenCalledWith(me));
  expect(isTutorialPending(42)).toBe(true);
});

it('그냥 로그인하면 튜토리얼 표시를 남기지 않는다', async () => {
  const onAuthenticated = vi.fn();
  render(<AuthPanel onAuthenticated={onAuthenticated} />);
  fill('아이디', 'newbie'); fill('비밀번호', 'password1');
  fireEvent.click(screen.getByRole('button', { name: '로그인' }));
  await waitFor(() => expect(onAuthenticated).toHaveBeenCalledWith(me));
  expect(isTutorialPending(42)).toBe(false);
});
