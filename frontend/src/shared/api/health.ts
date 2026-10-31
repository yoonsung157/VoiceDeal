export async function checkHealth(signal: AbortSignal): Promise<boolean> {
  const response = await fetch('/api/health', { signal });
  if (!response.ok) throw new Error('서버 연결 실패');
  const body: unknown = await response.json();
  return typeof body === 'object' && body !== null && 'status' in body && body.status === 'UP';
}
