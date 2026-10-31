# VoiceDeal

한국어 음성과 버튼으로 즐기는 가상 칩 카지노 웹 프로젝트. 현재는 서버·화면 골격이며 게임과 음성인식은 아직 구현하지 않았습니다.

설계, 작업 규칙, 다음 작업 3개는 [PROJECT.md](PROJECT.md)를 먼저 읽습니다.

## 개발 환경

- Java 21, Maven Wrapper(별도 Maven 설치 불필요)
- Node 24, npm (`frontend/package-lock.json` 사용)
- PostgreSQL 18.6: Windows ZIP 배포판을 `%USERPROFILE%/.voicedeal`에서 실행
- Java + Spring Boot 4.1.2 / Spring JDBC / Flyway
- React + TypeScript + Vite / Vitest

## 프론트엔드

```powershell
cd frontend
npm ci
npm run dev
```

http://127.0.0.1:5173 에서 확인합니다. 개발 서버는 `/api` 요청을 127.0.0.1:8080으로 전달합니다. 배포 시 같은 출처의 `/api` 라우팅은 별도 구성해야 합니다.

## 백엔드 — DB 없는 골격 확인

Java 21의 설치 디렉터리를 `JAVA_HOME`으로 설정한 뒤 실행합니다.

```powershell
cd backend
./mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=skeleton'
```

`GET http://127.0.0.1:8080/api/health`는 HTTP 서버 생존 확인용입니다. DB 연결을 보장하지 않습니다. `skeleton` 프로필은 DB와 Flyway 자동 구성을 제외하며 운영용으로 사용하지 않습니다.

## 백엔드 — PostgreSQL 연결

Windows PowerShell에서 다음 순서로 준비합니다. 저장 위치는 `%USERPROFILE%/.voicedeal/postgresql-18`이며 OneDrive 저장소 밖입니다. 다른 위치를 쓰려면 환경변수 `VOICEDEAL_DB_ROOT`를 지정합니다. AppData는 사용하지 않습니다. Codex 같은 MSIX 패키지 앱에서 실행하면 AppData 쓰기가 앱 전용 폴더로 몰래 바뀌어, 다른 셸에서 DB를 찾지 못하고 앱 제거 시 함께 삭제될 수 있기 때문입니다. Windows 서비스 등록이나 시스템 PATH 변경은 하지 않습니다. 관리자 계정이 아니라 평소 개발하는 Windows 사용자 계정으로 실행합니다.

최초 한 번, [PostgreSQL 공식 안내](https://www.postgresql.org/download/windows/)에 연결된 EDB ZIP을 받습니다. 기존 런타임이나 데이터가 있다면 아래 압축 해제를 다시 실행하지 않습니다. 버전 업그레이드는 별도 백업·호환성 확인 후 진행합니다.

```powershell
$dbRoot = if ($env:VOICEDEAL_DB_ROOT) { $env:VOICEDEAL_DB_ROOT } else { Join-Path $env:USERPROFILE '.voicedeal/postgresql-18' }
New-Item -ItemType Directory -Force $dbRoot | Out-Null
Invoke-WebRequest 'https://get.enterprisedb.com/postgresql/postgresql-18.6-5-windows-x64-binaries.zip' -OutFile (Join-Path $dbRoot 'postgresql.zip')
Expand-Archive -LiteralPath (Join-Path $dbRoot 'postgresql.zip') -DestinationPath (Join-Path $dbRoot 'runtime')
./scripts/local-db.ps1 init
./scripts/local-db.ps1 verify
```

초기화는 `voicedeal_admin` 관리 계정과 일반 `voicedeal` 계정, `voicedeal` DB를 만듭니다. 일반 계정에는 슈퍼유저·DB 생성·역할 생성 권한을 부여하지 않습니다. 초기화 재실행은 기존 클러스터와 계정 비밀번호를 변경하지 않습니다. 5432 포트 충돌은 다른 서버를 종료하지 않고 오류로 처리합니다.

접속은 `127.0.0.1:5432`, 인증은 SCRAM입니다. `admin.credential.xml`과 `app.credential.xml`은 Windows DPAPI로 암호화되므로 해당 Windows 사용자·컴퓨터에서만 읽을 수 있습니다. 디렉터리 접근은 현재 사용자와 SYSTEM으로 제한합니다. 파일을 다른 컴퓨터로 복사하는 방식은 자격증명 복구 방법이 아닙니다.

```powershell
./scripts/local-db.ps1 start
./scripts/local-db.ps1 status
./scripts/local-db.ps1 env
cd backend
./mvnw.cmd spring-boot:run
```

`env`는 현재 PowerShell 프로세스의 환경변수만 설정하고 비밀번호를 출력하지 않습니다. 별도 셸이나 `powershell -File`로 실행하면 부모 셸에 전달되지 않습니다. DB를 쓰는 백엔드를 먼저 종료한 뒤 루트에서 `./scripts/local-db.ps1 stop`으로 DB를 종료합니다. 정지 후에도 데이터는 유지됩니다.

수동 설정도 가능합니다. `backend/.env.example`은 참고용이며 Spring Boot가 자동으로 읽지 않습니다.

```powershell
$env:DB_URL = 'jdbc:postgresql://127.0.0.1:5432/voicedeal'
$env:DB_USER = 'voicedeal'
$env:DB_PASSWORD = '<로컬 DB 비밀번호>'
cd backend
./mvnw.cmd spring-boot:run
```

기본 프로필은 DB 연결을 요구합니다. `/actuator/health`는 DB를 포함한 상태 확인에 사용합니다. 업무 테이블 마이그레이션은 다음 작업에서 추가합니다. 원격 배포에서는 바인딩 주소를 `SERVER_ADDRESS` 등으로 별도 설정하고 인증·HTTPS를 구성해야 합니다.

## 검증

```powershell
cd frontend
npm run build
npm test
```

```powershell
cd backend
./mvnw.cmd verify
```

백엔드 컨텍스트 테스트는 `skeleton` 프로필을 사용하므로 실제 PostgreSQL 통합 테스트가 아닙니다. 실제 연결 검증은 `local-db.ps1 verify`와 기본 프로필 실행 후 `/actuator/health`, Flyway 로그·이력 테이블을 확인합니다.

### DB 스키마·제약 통합 테스트

`CoreSchemaMigrationTest`는 Flyway 마이그레이션을 실제 PostgreSQL에 적용하고 잔액·중복 요청·중복 지급 등의 제약을 확인합니다. 개발 DB `voicedeal`이 아닌 별도 `voicedeal_test` DB에 매번 임시 스키마를 만들고 끝나면 그 스키마만 삭제합니다. `TEST_DB_URL`이 없으면 건너뛰므로 DB 없이도 `verify`는 통과합니다.

```powershell
./scripts/local-db.ps1 test-db
./scripts/local-db.ps1 test-env
cd backend
./mvnw.cmd verify
```

`test-db`는 처음 한 번 테스트 DB를 만들며 기존 DB는 그대로 둡니다. `test-env`는 `env`와 마찬가지로 현재 PowerShell 프로세스에만 환경변수를 설정합니다.

작업용 Java와 Maven 다운로드·캐시는 `.tools/`에 둘 수 있으며 Git에 포함하지 않습니다. 이 폴더는 재현에 필수인 소스가 아니므로 다른 환경에서는 Java 21을 별도로 준비합니다.
