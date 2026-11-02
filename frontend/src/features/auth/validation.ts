// Mirrors backend user/AccountRules.java; the server re-checks everything.
export const normalizeLoginId = (value: string) => value.trim().toLowerCase();

export function loginIdError(value: string): string | undefined {
  return /^[a-z0-9_]{4,20}$/.test(normalizeLoginId(value)) ? undefined : '아이디는 영문 소문자, 숫자, _로 4~20자여야 해요.';
}

// BCrypt only uses the first 72 bytes, so the limit is in UTF-8 bytes (72 Latin characters, fewer for Korean).
export function passwordError(value: string): string | undefined {
  const ok = [...value].length >= 8 && new TextEncoder().encode(value).length <= 72;
  return ok ? undefined : '비밀번호는 8자 이상, 영문 기준 72자 이하여야 해요.';
}

export function nicknameError(value: string): string | undefined {
  const nickname = value.trim();
  const length = [...nickname].length;
  const ok = length >= 1 && length <= 30 && !/[\u0000-\u001f\u007f-\u009f]/.test(nickname);
  return ok ? undefined : '닉네임은 1~30자여야 해요.';
}
