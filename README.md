# VoiceDeal

한국어 음성과 버튼으로 즐기는 가상 칩 카지노 웹 프로젝트. 현재는 서버·화면 골격이며 게임과 음성인식은 아직 구현하지 않았습니다.

설계, 작업 규칙, 다음 작업 3개는 [PROJECT.md](PROJECT.md)를 먼저 읽습니다.

## 개발 환경

- Java 21, Maven Wrapper(별도 Maven 설치 불필요)
- Node 24, npm (`frontend/package-lock.json` 사용)
- PostgreSQL: 실제 DB 실행 환경은 별도 준비 필요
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

로컬 DB와 전용 사용자를 준비한 뒤 환경변수를 설정합니다. `backend/.env.example`은 참고용이며 Spring Boot가 자동으로 읽지 않습니다.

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

현재 백엔드 컨텍스트 테스트는 `skeleton` 프로필을 사용하므로 실제 PostgreSQL 통합 테스트가 아닙니다.

작업용 Java와 Maven 다운로드·캐시는 `.tools/`에 둘 수 있으며 Git에 포함하지 않습니다. 이 폴더는 재현에 필수인 소스가 아니므로 다른 환경에서는 Java 21을 별도로 준비합니다.
