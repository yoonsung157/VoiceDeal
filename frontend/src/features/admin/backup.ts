// 대시보드의 서버 밖(Google Drive) 백업 상태. 판정은 서버(AdminBackupStatus)가 하고, 여기서는 보여 줄 문구만 정한다.
import { isObject } from '../../shared/api/client';

export type BackupState = 'OK' | 'FAILED' | 'SKIPPED' | 'STALE' | 'NONE';
export interface BackupStatus { state: BackupState; lastAttemptAt: string | null; lastSuccessAt: string | null; file: string | null }

const STATES: BackupState[] = ['OK', 'FAILED', 'SKIPPED', 'STALE', 'NONE'];
const isText = (v: unknown) => v === null || typeof v === 'string';
export const isBackupStatus = (v: unknown): v is BackupStatus => isObject(v) && STATES.includes(v.state as BackupState)
  && isText(v.lastAttemptAt) && isText(v.lastSuccessAt) && isText(v.file);

/** ok는 정상, warn은 확인이 필요함, muted는 서버 밖 백업을 쓰지 않는 환경(로컬 개발 등). */
export function backupNotice(status: BackupStatus | undefined): { tone: 'ok' | 'warn' | 'muted'; title: string; detail: string } {
  switch (status?.state) {
    case 'OK': return { tone: 'ok', title: '서버 밖 백업 정상', detail: 'Google Drive에 매일 03:00 암호화 사본을 올리고 있어요.' };
    case 'FAILED': return { tone: 'warn', title: '서버 밖 백업 실패', detail: '마지막 Drive 올리기가 실패했어요. 서버 보관은 남아 있어요. 서버 /var/log/voicedeal-backup.log를 확인해 주세요(Google 연결 만료면 docs/개발가이드.md 절차로 다시 연결).' };
    case 'STALE': return { tone: 'warn', title: '서버 밖 백업이 하루 넘게 없음', detail: '26시간 넘게 Drive 올리기에 성공하지 못했어요. 백업 작업이 멈췄거나 계속 실패하고 있어요. 서버 로그를 확인해 주세요.' };
    case 'SKIPPED': return { tone: 'warn', title: '서버 밖 백업 꺼짐', detail: 'Google Drive 연결이나 비밀문구가 없어 서버에만 보관하고 있어요.' };
    default: return { tone: 'muted', title: '서버 밖 백업 정보 없음', detail: '이 서버에는 백업 결과 파일이 없어요(로컬 개발 환경이면 정상).' };
  }
}
