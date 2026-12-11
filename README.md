# VoiceDeal

> 한국어 음성과 버튼으로 즐기는 **가상 칩** 카지노 웹 게임입니다. 실제 돈은 오가지 않는 개인 포트폴리오 프로젝트이고, 운영 중입니다(https://15-165-249-211.sslip.io).

"블랙잭 가자", "뱅커에 오천", "콜", "내 잔액 얼마야"처럼 말하면 화면 이동·베팅·게임 행동이 실행됩니다. 음성은 브라우저 내장 인식(Web Speech API, `ko-KR`)이 글자로 받아 적고, 화면이 그 문장을 명령으로 해석합니다. 승패·배당·칩 정산은 모두 서버가 합니다.

## 한눈에 보기

게임은 16개이고, 진행 방식에 따라 세 종류로 나뉩니다. 모든 게임을 버튼과 음성으로 할 수 있습니다.

| 종류 | 게임 | 진행 방식 |
| --- | --- | --- |
| 혼자 하는 판 (9) | 블랙잭, 슬롯, 룰렛, 다이사이, 비디오 포커, 너구리 찾기, 얼티밋 홀덤, 바카라(스퀴즈), 드래곤타이거(스퀴즈) | 요청을 보내면 서버가 결과를 정하고, 화면은 그 결과를 연출합니다. |
| 모두가 보는 공유 판 (4) | 바카라, 드래곤 타이거, 너구리 크래시, 너구리 경주 | 서버가 판을 쉬지 않고 돌리고, 접속한 모든 사람이 같은 판에 겁니다. |
| 멀티 포커 (3) | 세븐 포커(2~4명), 텍사스 홀덤(2~6명), 하이로우(2~4명) | 방을 만들어 다른 회원과 칩을 걸고 겨룹니다. 차례·시간 초과는 서버가 관리합니다. |

그 밖의 기능은 회원(가입 때 10,000칩, 하루 무료 충전), 상점(카드 뒷면·딜러·테이블·캐릭터·닉네임 꾸미기), 친구와 게임 초대, 게임 채팅, 메시지함, 문의·오류 신고, 랭킹, 공지 띠, 관리자 화면, 첫 로그인 튜토리얼, 소리·연출 속도 설정입니다. 화면 목록은 `frontend/src/app/routes.ts`에 있습니다.

## 전체 구조

서버 한 대(AWS EC2 서울)에 웹 서버·앱 서버·DB를 함께 올립니다. Docker는 쓰지 않습니다.

```mermaid
flowchart LR
  B["브라우저<br/>React 화면 + 음성 인식"] -- HTTPS --> C["Caddy<br/>HTTPS 인증서 · 화면 파일"]
  C -- "/api (REST · WebSocket)" --> S["Spring Boot<br/>게임 규칙 · 칩 정산 · 회원"]
  S --> D[("PostgreSQL<br/>Flyway 마이그레이션")]
  S -. "예약 작업(1초 주기)<br/>공유 판 · 포커 시간" .-> S
  D -. "매일 백업" .-> G["Google Drive"]
```

## 코드를 읽기 전에 알아 두면 좋은 설계

1. **판정은 서버가 합니다.** 화면은 상태를 보여 주고 요청만 보냅니다. 카드 섞기·난수(`SecureRandom`)·배당·정산은 모두 백엔드에 있고, 공개 전의 카드는 응답에 싣지 않습니다.
2. **칩은 장부로만 움직입니다.** 잔액이 바뀔 때마다 `chip_transactions`에 한 줄을 남깁니다. 칩 이동은 회원 줄을 잠근 뒤 `chip/ChipLedger` 한 곳에서 합니다.
3. **같은 요청은 한 번만 처리합니다.** 칩이 움직이는 요청에는 화면이 만든 `requestId`를 붙입니다. 서버는 결과를 `action_requests`에 저장해 두고, 같은 ID가 다시 오면 다시 처리하지 않고 저장한 응답을 돌려줍니다(`common/IdempotentRequests`). 응답이 끊기면 화면이 같은 ID로 결과를 다시 묻습니다.
4. **실시간 알림은 "바뀜" 신호만 보냅니다.** WebSocket으로는 무엇이 바뀌었다는 신호만 오고, 화면은 HTTP로 상태를 다시 읽습니다(`common/ChangeSocket`).
5. **시간이 걸린 진행은 서버 예약 작업이 맡습니다.** 공유 판의 단계 넘기기와 포커의 시간 초과는 DB 시각을 기준으로 서버가 처리합니다.
6. **음성은 문장 해석입니다.** 받아 적은 문장을 게임마다 있는 `voiceCommand.ts`가 명령으로 바꿉니다. 부정하거나 모호한 말은 실행하지 않는 것이 원칙입니다. 게임 화면의 공통 음성 칸은 `features/voice/GameVoice.tsx`입니다.

## 기술 스택

| 영역 | 사용 기술 |
| --- | --- |
| 프론트엔드 | React 19, TypeScript, Vite, Vitest(화면 테스트는 jsdom·Testing Library). UI·상태 라이브러리 없이 HTML/CSS/SVG로 그림 |
| 백엔드 | Java 21, Spring Boot 4.1, Spring JDBC(ORM 없음), Spring Security·Spring Session(JDBC), WebSocket |
| 데이터베이스 | PostgreSQL 18, Flyway(`backend/src/main/resources/db/migration`) |
| 운영 | AWS EC2 t4g.small(ARM), Ubuntu 24.04, Caddy, systemd, Google Drive 백업(rclone) |
| 디자인 | Figma Cyber Neon 테마의 색(`frontend/src/app/styles.css` 맨 위 변수) |

## 폴더 구조

```text
VoiceDeal/
├─ frontend/src/
│  ├─ app/          # 앱 시작, 화면 경로(routes.ts), 공통 스타일
│  ├─ pages/        # 로비·상점·마이페이지·관리자 같은 화면
│  ├─ features/     # 게임·기능별 폴더(blackjack, holdem, crash, voice, shop …)
│  └─ shared/       # 공통 API 호출(api/client.ts), UI, 한국어 숫자 해석, 소리
├─ backend/src/main/java/com/voicedeal/
│  ├─ <게임 이름>/   # 게임마다 Controller·Service·Repository·규칙
│  ├─ chip/ game/ card/   # 칩 장부, 공통 게임 세션, 카드·슈
│  ├─ poker/ livetable/   # 멀티 포커 공통, 공유 판 공통
│  ├─ user/ admin/ …      # 회원, 관리자, 메시지, 친구, 상점 등
│  └─ common/       # 보안 설정, 오류 처리, 같은 요청 처리, WebSocket 알림
├─ infra/lightsail/  # 서버 설치·배포·백업 스크립트와 Caddy 설정(이름의 lightsail은 옛 이름)
├─ scripts/          # 로컬 DB, 배포, 작업 폴더 정리 스크립트(Windows PowerShell)
└─ docs/             # 진행 기록, 코드 작성 과정
```

## 빠르게 실행해 보기

필요한 것: Java 21, Node 22.12 이상, PostgreSQL 18(Windows에서는 `scripts/local-db.ps1`이 관리). 처음 한 번은 아래 ["백엔드 — PostgreSQL 연결"](#백엔드--postgresql-연결) 절대로 DB를 준비합니다.

```powershell
# 1) DB 켜기와 접속 정보 넣기(같은 PowerShell 창에서 이어서 실행)
./scripts/local-db.ps1 start
./scripts/local-db.ps1 env

# 2) 백엔드(http://127.0.0.1:8080)
cd backend
./mvnw.cmd spring-boot:run

# 3) 프론트엔드(다른 창에서, http://127.0.0.1:5173)
cd frontend
npm ci
npm run dev
```

DB 없이 서버가 뜨는지만 보려면 `skeleton` 프로필을 씁니다(["백엔드 — DB 없는 골격 확인"](#백엔드--db-없는-골격-확인)). 테스트는 프론트 `npm test`, 백엔드 `./mvnw.cmd verify`입니다(["검증 명령"](#검증-명령)).

## 문서 안내

| 문서 | 내용 |
| --- | --- |
| [PROJECT.md](PROJECT.md) | 확정된 설계, 게임별 규칙, 작업·커밋 규칙, 지금 할 일. 모든 작업의 기준 문서 |
| [docs/진행기록.md](docs/진행기록.md) | 날짜별로 무엇을 했는지 |
| [docs/코드작성과정.md](docs/코드작성과정.md) | 작업마다 고친 파일, 고른 방법과 이유, 테스트 결과 |
| 이 README 아래 | 기능별 실행 방법, API 목록, 관리자 화면, 검증, 배포 절차 |

이 프로젝트는 여러 AI 코딩 세션이 함께 만듭니다. 세션마다 자기 git worktree와 `codex/` 브랜치에서 작업한 뒤 `main`에 합치며, 자세한 규칙은 PROJECT.md "커밋 및 브랜치 규칙"에 있습니다.

---

아래부터는 기능별 실행 방법·API·운영 절차를 자세히 적은 참고 문서입니다.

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

http://127.0.0.1:5173 에서 확인합니다. 개발 서버는 `/api` 요청과 WebSocket(`/api/seven-poker/ws`·`/api/live-tables/ws`·`/api/chat/ws`)을 127.0.0.1:8080으로 전달합니다(환경변수 `VOICEDEAL_API_TARGET`으로 바꿀 수 있음). 게임 화면(`#/baccarat`, `#/baccarat-squeeze`, `#/blackjack`, `#/slot`, `#/roulette`, `#/sic-bo`, `#/video-poker`, `#/dragon-tiger`, `#/dragon-tiger-squeeze`, `#/raccoon-hunt`, `#/ultimate-holdem`, `#/crash`, `#/raccoon-race`, `#/seven-poker`, `#/seven-poker/<방 번호>`, `#/holdem`, `#/holdem/<방 번호>`, `#/hilo`, `#/hilo/<방 번호>`)을 쓰려면 DB를 쓰는 백엔드를 8080으로 띄우고(아래 "백엔드 — PostgreSQL 연결") 화면에서 가입·로그인합니다. 운영에서는 Caddy가 같은 출처의 `/api`를 백엔드로 넘깁니다.

음성 칸이 화면 밖에 있으면 오른쪽 아래(휴대폰은 아래 베팅 칸 오른쪽 구석)에 작은 **말하기** 버튼이 떠서, 스크롤하지 않고 누르는 동안 말할 수 있습니다(`features/voice/GameVoice.tsx`, 칸이 보이거나 상시 듣기 중이면 숨김). 음성 칸은 "누르고 말하기"(누르는 동안 듣고 놓으면 보냄) 옆에 **상시 듣기** 켜기/끄기가 있습니다(`features/voice/continuous.ts`, 실제 브라우저 인식이 될 때만). 켜 두면 한 문장이 끝날 때마다 누르고 말하기와 같은 처리로 바로 보냅니다(받을 수 없는 때 들린 말은 적용하지 않고 알림만). 판·금액 표식은 그 문장을 말하기 시작한 직후(첫 중간 결과)에 잡아, 말하는 사이 상대가 레이즈하는 등 상황이 바뀌면 실행하지 않습니다. 다른 탭·앱으로 가거나 게임 화면을 나가거나 5분 동안 들린 문장이 없으면 꺼지고, 브라우저가 인식을 스스로 끝내면 꺼질 때까지 다시 시작합니다.

**어느 화면에서나 음성(화면 이동·잔액)**: 상단 바의 마이크 버튼(`features/voice/VoiceNav.tsx`)을 누르는 동안 말하면 "블랙잭 가자"·"바카라 스퀴즈 열어"·"로비"·"상점 열어"·"마이페이지"·"친구"로 화면을 옮기고, "내 잔액 얼마야"에는 잔액을 글자로 보여 줍니다(해석 `features/voice/navCommand.ts`). 게임 화면의 음성 칸도 게임 명령이 아닌 말을 같은 방식으로 알아듣습니다(게임 명령과 헷갈리지 않게 "가자·열어" 같은 말이 있거나 장소 이름만 말했을 때만). ⚙ 설정의 **음성 계속 켜두기**를 켜면 누르지 않아도 계속 듣습니다: 게임 화면에서는 그 게임 음성 칸이 상시 듣기를 바로 켜고(5분 꺼짐 없음), 다른 화면에서는 상단 마이크가 듣습니다. 다른 탭으로 가면 쉬었다가 돌아오면 다시 듣고, 계속 듣는 중 못 알아들은 말은 조용히 넘깁니다. 설정은 브라우저에 저장됩니다(`features/voice/alwaysOn.ts`). 잔액을 소리로 읽지 않는 것은 계속 듣는 중 읽어 준 말을 다시 알아들을 수 있어서입니다.

**연출 속도**: ⚙ 설정의 "연출"에서 보통·빠르게·즉시를 고르면 블랙잭·얼티밋 홀덤·비디오 포커·스퀴즈(바카라·드래곤 타이거)의 카드 공개 간격과 결과까지 기다리는 시간이 그대로·절반·0이 됩니다(`shared/revealSpeed.ts`, 브라우저에 저장). 서버가 시간을 정하는 공유 테이블·크래시·경주와 포커 방은 바뀌지 않습니다.

음성 인식은 브라우저 기능을 씁니다. 되는 곳: PC Chrome, 아이폰 Safari(2026-11-04 사용자 확인). 안드로이드 Chrome은 같은 인식 기능이 있어 켜 두었지만 실제 기기로는 확인하지 않았습니다(Edge도 미검증). 아이폰의 Chrome·네이버·카카오톡 같은 다른 브라우저는 인식 기능이 있는 것처럼 보이지만 눌러도 반응이 없어, 음성 버튼을 끄고 "Safari로 열어 주세요"를 보여 줍니다(`features/voice/inputs.ts`의 `iosNeedsSafari`, user agent의 CriOS·NAVER·KAKAOTALK 등 표시로 가림). 아이패드 Safari는 PC처럼 자신을 알려 그대로 씁니다.

**설정과 소리**: 상단 ⚙ 설정 버튼(`shared/ui/SettingsButton.tsx`)을 누르면 소리 칸과, 로그인했을 때는 **튜토리얼 다시 보기**가 있는 안내 칸이 열립니다. 소리를 꺼 두면 버튼 귀퉁이에 🔇가 붙습니다. 소리 칸에서 켜기/끄기·볼륨·효과음·알림음·배경음을 고릅니다(기본 켬·60%, 브라우저에 저장). 효과음은 파일 없이 Web Audio로 합성합니다(`shared/sound/`: `settings.ts` 설정, `recipes.ts` 소리 정의, `engine.ts` 재생 조건). 브라우저는 처음 누르기 전에는 소리를 막아서 첫 누름·키 입력 때 소리 장치를 켭니다. 음성 인식이 듣는 동안(권한 요청~처리)은 효과음이 마이크에 들어가지 않게 내지 않고, 상시 듣기 중에는 절반 크기로, 탭이 가려져 있으면 알림음만 냅니다. 같은 소리는 80ms 안에 한 번입니다. 지금 나는 소리: 칩 올리기(칩 금액 4단계), 칩 받기(결과 연출이 끝나 상단 잔액이 오를 때, 10만 칩 이상이면 큰 이김), 무료 충전, 서버 거절(상태를 바꾸는 요청, 관리자·채팅 제외), 음성 듣기 시작·끝·적용·실패, 상시 듣기 켬·끔. 게임별 소리도 모두 있습니다(2026-11-05): 카드 나눔·뒤집기(딜러 홀 카드·스퀴즈 마지막 카드는 무겁게), 스퀴즈 끌기·단계, 공유 판의 새 판 벨·새 슈 섞기·남은 5초 똑딱·마감, 슬롯 레버·릴 멈춤·긴장음·당첨·잭팟, 룰렛 공·떨어짐, 다이사이 컵·주사위·트리플, 너구리 찾기 땅 파기·두두둑·뿅, 크래시 시동·발소리·로켓·배수 단계·멈춤·터짐, 경주 호루라기·발소리·환호, 멀티 포커 들어옴·나감·섞기·칩·폴드·**내 차례 알림**(탭이 가려져도 남)·남은 5초 경고·팟, 짐 소리, 채팅·메시지 알림, 상점 구매·착용. 소리는 화면에 보이는 값이 바뀔 때 내는 공통 훅(`shared/sound/useSound.ts`: 보이는 수가 늘 때·결과 키가 새로 뜰 때·단계에 들어갈 때)으로 붙여, 화면 연출과 같은 순간에 납니다(처음 그릴 때·새로고침해 이어 볼 때는 조용). 배경음은 기본 꺼짐이고 ⚙ 설정에서 켭니다: 로비 라운지·카드 게임 재즈·머신 밝게·멀티 포커 조용히(`shared/sound/music.ts`, 마디마다 화음 하나), 크래시·경주·관리자에는 없고, 음성 인식이 듣는 동안과 탭이 가려진 동안은 쉽니다.

한 자리에만 거는 게임은 자리와 금액(자리가 없는 게임은 금액)만 말해도 "시작" 없이 바로 시작합니다: 바카라(스퀴즈) "뱅커에 오천", 블랙잭·비디오 포커 "천", 슬롯 "천"(스핀), 너구리 찾기 "가운데 동굴 천", 얼티밋 홀덤 "앤티 오백"(트립스는 "트립스 백"을 먼저 말하면 함께 걸림), 너구리 크래시 "천", 너구리 경주 "1번 천". 자리만 또는 금액만 말하면(자리가 있는 게임) 고르기만 하고 "시작"·"걸어"를 기다립니다. 여러 자리에 나눠 거는 룰렛·다이사이·드래곤 타이거는 그대로 "걸어"·"굴려"·"스핀" 등으로 시작하고, 공유 바카라 테이블은 원래 말하면 바로 걸립니다.

로그인하면 상단 머리글(화면 위에 고정)의 오른쪽에 메시지함(✉, 안 읽은 수 배지)과 보유 칩이 보입니다. 게임 요청이 끝나거나 화면을 옮기거나 창으로 돌아올 때 `/api/chips/balance`를 다시 읽습니다. 닉네임을 누르면 마이페이지(`#/my`)로 가서 닉네임·비밀번호 변경, 로그아웃, 탈퇴를 합니다. 로비에는 로그인하지 않았을 때만 로그인·가입 영역이 나옵니다. 회원가입 직후에는 여섯 장짜리 첫 안내(환영·게임 고르기·말로 베팅하기·무료 충전·위쪽 메뉴·시작)가 한 번 뜹니다. 가입한 회원 id를 브라우저 `localStorage`(`voicedeal.tutorial.pending`)에 적어 두었다가 닫으면 지우므로, 가입 직후 새로고침해도 남고 그냥 로그인할 때는 뜨지 않습니다. 상단 ⚙ 설정의 **튜토리얼 다시 보기**로 언제든 다시 봅니다(`features/onboarding/Tutorial.tsx`).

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

기본 프로필은 DB 연결을 요구합니다. `/actuator/health`는 DB를 포함한 상태 확인에 사용합니다. 실행 시 Flyway가 `backend/src/main/resources/db/migration`의 V1~V44과 반복 마이그레이션 `R__shop_prices.sql`을 차례로 적용합니다. 원격 배포에서는 바인딩 주소를 `SERVER_ADDRESS` 등으로 별도 설정하고 인증·HTTPS를 구성해야 합니다.

## 로그인·회원과 게임 API

게임 API는 로그인한 사용자만 쓸 수 있고, 사용자는 `SESSION` 쿠키(HttpOnly·Secure·SameSite=Lax, 최대 7일, 서버 DB의 `spring_session`에 저장)로 식별합니다. 상태를 바꾸는 요청은 `XSRF-TOKEN` 쿠키 값을 `X-XSRF-TOKEN` 헤더로 보내야 합니다(`frontend/src/shared/api/client.ts`가 처리). 로컬 `http://localhost`에서도 브라우저가 Secure 쿠키를 허용합니다. 다른 주소의 http로 띄울 때만 `COOKIE_SECURE=false`를 지정합니다. 화면을 처음 열 때의 로그인 확인(`GET /api/me`)이 연결 실패·5xx로 끝나면(배포·재시작 중) "서버에 다시 연결하는 중"을 보이며 3초마다 다시 확인하고, 약 2분 넘게 안 되면 새로고침을 안내합니다(`features/auth/useAuth.ts`). 로그인한 뒤에는 요청이 연결 실패·5xx로 끝나면 `/api/health`를 3초마다 확인해, 서버가 돌아오면 못 불러온 로비 최근 게임·랭킹·상점·문의 기록·상단 잔액과 게임 첫 화면(서버에 연결할 수 없어요)을 새로고침 없이 다시 불러옵니다(`shared/api/serverBack.ts`).

| 메서드·경로 | 설명 |
| --- | --- |
| `POST /api/auth/signup` `{loginId, password, nickname}` | 가입과 10,000칩 지급, 바로 로그인. 아이디는 영문 소문자·숫자·_ 4~20자(대문자는 소문자로), 비밀번호는 8자 이상·UTF-8 72바이트 이하. 같은 접속 주소(IPv6는 /64)에서는 24시간에 한 계정만(탈퇴한 계정도 셈, 넘으면 429 `SIGNUP_IP_LIMIT`). 주소는 Caddy가 넘긴 X-Forwarded-For를 Tomcat이 푼 값이고 `users.signup_ip`(V36)에 남는다. 루프백(로컬 개발·테스트)은 제한하지 않는다. 같은 주소의 가입 시도(성공·"이미 쓰는 아이디" 포함)가 1시간에 10번이면 1시간 429 `SIGNUP_TOO_MANY` |
| `POST /api/auth/login` `{loginId, password}` · `POST /api/auth/logout` | 로그인(세션 ID 교체)·로그아웃. 같은 아이디를 같은 접속 주소에서 5번 연속 틀리면 그 주소에서만 5분간 429 `LOGIN_LOCKED`(다른 곳의 주인은 그대로 로그인). 한 주소의 로그인 실패가 어느 아이디든 합쳐 20번이면 그 주소는 15분간 429. 형식이 틀린 아이디는 바로 `LOGIN_FAILED` |
| `GET /api/me` · `PATCH /api/me/nickname` `{nickname}` | 내 정보(`id, loginId, nickname, balance`)·닉네임 변경 |
| `POST /api/me/password` `{currentPassword, newPassword}` | 비밀번호 변경. 다른 기기 세션은 끝나고 지금 세션은 ID와 CSRF 토큰이 새로 바뀐다. 비밀번호 변경·탈퇴의 현재 비밀번호를 5번 틀리면 5분간 429 `PASSWORD_LOCKED` |
| `DELETE /api/me` `{password}` | 탈퇴(비활성화). 거래 기록은 남고 아이디는 다시 쓸 수 없다 |
| `GET /api/messages?page=` | 내 메시지함(최근 20개씩, `items[].{id,title,body,chips,createdAt,read,claimed}`, `unread`, `unclaimed`) |
| `POST /api/messages/{id}/read` | 읽음 처리(204). 다른 회원의 메시지는 404 |
| `POST /api/messages/{id}/claim` `{requestId}` | 붙은 칩 받기(`MESSAGE_GIFT` 거래). 같은 requestId 재전송은 같은 결과, 이미 받았으면 409 `ALREADY_CLAIMED`, 게임 중·포커 착석 중이면 409 `GAME_IN_PROGRESS` |
| `POST /api/messages/delete` `{scope}` | `READ`는 읽은 메시지, `ALL`은 전부를 내 목록에서 지운다(`deleted`·`kept` 반환). 받지 않은 칩이 붙은 메시지는 남긴다. 관리자 발송 기록과 칩 거래 연결은 그대로(V9 `deleted_at`) |
| `POST /api/inquiries` `{requestId, title, body}` | 문의 남기기(제목 1~60자, 내용 1~1,000자). 같은 requestId 재전송은 같은 결과, 답변 대기 문의가 3개면 409 `TOO_MANY_OPEN` |
| `GET /api/inquiries?page=` | 내 문의(최근 20개씩, `items[].{id,title,body,createdAt,answer,answeredAt}`, `total`, `open`) |
| `POST /api/error-reports` `{requestId, message, route, userAgent, appVersion, clientErrors, images}` | 오류 신고(모든 화면 맨 아래 버튼, 로그인한 회원만). 최근 화면 오류 20개까지, 사진 3장·장마다 1.5MB까지(400 `INVALID_IMAGE`), 사진은 하루 9장까지(409 `TOO_MANY_IMAGES`, 사진 없이는 계속 남길 수 있음), 한 시간에 5번(409 `TOO_MANY_REPORTS`). 사진은 처리하고 30일 뒤, 처리하지 않았으면 90일 뒤 지운다(글은 남김) |
| `GET /api/me/recent-games` · `GET /api/ranking` | 최근 플레이한 게임·칩 랭킹 상위 3명(아래 "관리자 페이지" 절 끝의 로비 설명) |
| `GET /api/shop` | 상점 상품(`items[].{id,kind,name,price,owned}`, 가격 0인 기본 상품은 항상 `owned`)과 착용 중인 `cardBack`·`dealer`, `balance` |
| `POST /api/shop/{itemId}/buy` `{requestId}` | 칩으로 사기(`SHOP_PURCHASE` 거래). 같은 requestId 재전송은 같은 결과, 이미 가졌으면 409 `ALREADY_OWNED`, 잔액 부족 409 `INSUFFICIENT_BALANCE`, 게임 중·포커 착석 중 409 `GAME_IN_PROGRESS` |
| `POST /api/shop/equip` `{itemId}` | 가진 상품 착용(종류마다 하나). 없으면 409 `NOT_OWNED`. `/api/me`에도 `cardBack`·`dealer`가 실린다 |

`dev` 프로필에서는 테스트 편의를 위해 `X-Dev-User-Id` 헤더도 그 사용자로 로그인한 것으로 인정하고, `POST /api/dev/users` `{nickname}`로 로그인할 수 없는 개발용 사용자를 만들 수 있습니다(세션 쿠키 없는 요청은 CSRF 검사 제외). 인증이 아니므로 운영에서 `dev` 프로필을 켜지 않습니다. 기본 프로필에서는 이 헤더와 API를 무시합니다.

```powershell
./scripts/local-db.ps1 env
cd backend
./mvnw.cmd spring-boot:run
```

| 메서드·경로 | 설명 |
| --- | --- |
| `GET /api/chips/balance` | 잔액 |
| `POST /api/chips/top-up` `{requestId}` | 잔액 100칩 미만·미정산 게임 없음일 때 10,000칩 충전. 회원마다 하루(한국 시간 0시 기준) 4번 + 관리자가 그날 더 준 횟수까지, 응답 `remainingToday`, 다 쓰면 409 `TOP_UP_DAILY_LIMIT` |
| `GET /api/baccarat/table` · `GET /api/dragon-tiger/table` | 공유 테이블 상태: 단계(`IDLE`·`BETTING`·`CLOSING`·`SHOWING`), 판 번호, 단계 끝 시각·결과 시각·서버 시각, 슈 번호·새 슈·남은 카드, 접속자 수, 자리별 합계·인원, 내 베팅(정산 뒤 결과·지급), 결과(정산된 판), 잔액, 이 슈의 결과 기록 |
| `POST /api/baccarat/table/bets` · `/api/dragon-tiger/table/bets` `{requestId, roundId, bets:[{spot, stake}]}` | 이번 판에 걸기(바로 차감, 한 판에 한 번). 바카라는 한 자리, 드래곤 타이거는 `DRAGON`·`TIGER`·`TIE`·`SUITED_TIE` 여러 자리. 오류 `BETTING_CLOSED`·`STALE_ROUND`·`ALREADY_BET`·`INVALID_BET`·`INSUFFICIENT_BALANCE` |
| `POST /api/baccarat/table/cancel` · `/api/dragon-tiger/table/cancel` `{requestId, roundId}` | 마감 전 이번 판 내 베팅을 모두 물림(`NO_BET`). 알림은 `/api/live-tables/ws?game=BACCARAT`(또는 `DRAGON_TIGER`)의 `table-changed` |
| `GET /api/crash/table` | 너구리 크래시 공유 판 상태: 단계(`IDLE`·`BETTING`·`RUNNING`·`SHOWING`), 판 번호, 베팅 마감·다음 판 시각, 배수가 오르기 시작한 시각·서버 시각·빠르기(`growth`, 배수 = e^(growth·지난 초))·최대 100배, 터진 배수(터진 뒤에만), 접속자 수, 잔액, 내 베팅(멈춘 배수·결과), 이번 판 건 사람(닉네임·금액·멈춘 배수), 최근 터진 배수 20개 |
| `POST /api/crash/table/bets` `{requestId, roundId, stake}` | 이번 판에 걸기(100칩 이상 100칩 단위, 최대 없음, 한 판에 한 번, 자동 멈춤 없음). 오류 `BETTING_CLOSED`·`STALE_ROUND`·`ALREADY_BET`·`INVALID_BET`·`INSUFFICIENT_BALANCE` |
| `POST /api/crash/table/cancel` · `/api/crash/table/cashout` `{requestId, roundId}` | 마감 전 취소, 배수가 오르는 동안 요청이 서버에 닿은 순간(DB 시각) 배수로 멈춰 받기(`NOT_RUNNING`·`CRASHED`·`ALREADY_CASHED_OUT`·`NO_BET`). 알림은 `/api/live-tables/ws?game=CRASH`의 `table-changed` |
| `GET /api/raccoon-race/table` | 너구리 경주 공유 판 상태: 단계(`IDLE`·`BETTING`·`RUNNING`·`SHOWING`), 판 번호, 단계 끝 시각(베팅 마감·경주 끝·다음 판), 출발 시각·서버 시각, 배당 2.9, 너구리마다 8구간 통과 시각(`splits`, 출발 뒤 ms — 출발한 뒤에만), 1등(`winner`, 결과 때만), 접속자 수, 잔액, 내 베팅(너구리·금액·결과), 이번 판 건 사람, 너구리별 걸린 칩 합(`laneTotals`), 최근 1등 20개 |
| `POST /api/raccoon-race/table/bets` `{requestId, roundId, lane, stake}` | 1~3번 너구리 하나에 걸기(100칩 이상 100칩 단위, 최대 없음, 한 판에 한 번). 1등이면 원금 포함 2.9배. 오류 `INVALID_LANE`·`BETTING_CLOSED`·`STALE_ROUND`·`ALREADY_BET`·`INVALID_BET`·`INSUFFICIENT_BALANCE` |
| `POST /api/raccoon-race/table/cancel` `{requestId, roundId}` | 마감 전 취소(`NO_BET`). 알림은 `/api/live-tables/ws?game=RACCOON_RACE`의 `table-changed` |
| `GET /api/squeeze/{baccarat|dragon-tiger}/state` | 바카라(스퀴즈)·드래곤타이거(스퀴즈) 잔액과 마지막 판 번호 |
| `POST /api/squeeze/baccarat/rounds` `{requestId, target, stake, expectedRoundNo}` | 혼자 하는 스퀴즈 바카라 한 판: 차감·배분(판마다 새 8덱)·정산을 한 번에 하고 카드와 조일 카드(`squeeze: {side, index}`)를 준다 |
| `POST /api/squeeze/dragon-tiger/rounds` `{requestId, bets:[{spot, stake}], expectedRoundNo}` | 혼자 하는 스퀴즈 드래곤타이거 한 판(자리 여러 개). `squeeze`는 DRAGON 또는 TIGER |
| `GET /api/chat?channel=…` | 게임 화면 채팅의 하루 안 최근 50개(오래된 것부터: 닉네임·내용·시각·내 것·관리자 여부)와 관리자 삭제 권한. 채널은 게임 주소 이름(`baccarat`, `crash` 등), 방이 있는 게임은 방마다(`seven-poker/12`, `holdem/7`, `hilo/5`). 방 채팅은 그 방에 지금 앉아 있는 사람만 읽고 쓴다(관리자 예외, 아니면 403 `CHAT_ROOM_ONLY`). 오류 `INVALID_CHANNEL` |
| `POST /api/chat` `{channel, body}` · `DELETE /api/chat/{id}` | 채팅 보내기(제어 문자·연속 공백 정리 후 1~200자, 한 사람 1초에 한 번: `EMPTY_MESSAGE`·`MESSAGE_TOO_LONG`·`CHAT_TOO_FAST`), 관리자만 지우기(화면에서 바로 빠짐). 채팅은 하루만 남기고, 한 시간마다 하루 지난 메시지를 지운다(`ChatCleanup`). 알림은 `/api/chat/ws?channel=…`의 `chat-changed` |
| `GET /api/blackjack/state` | 잔액, 마지막 판 번호, 가장 최근 판의 공개 상태(진행 중이면 이어서 진행) |
| `POST /api/blackjack/rounds` `{requestId, stake, expectedRoundNo}` | 블랙잭 시작. 본 베팅 차감 후 카드를 나누고, 블랙잭이면 바로 정산 |
| `POST /api/blackjack/rounds/{roundId}/actions` `{requestId, action, expectedVersion}` | `INSURE`·`DECLINE_INSURANCE`·`HIT`·`STAND`·`DOUBLE`·`SPLIT`. 보험·더블·스플릿은 추가 금액 차감 |
| `GET /api/slot/state` | 잔액과 마지막 스핀 번호 |
| `POST /api/slot/spins` `{requestId, stake, expectedRoundNo}` | 슬롯 스핀. 차감·릴 멈춤·결과·정산을 한 번에 처리(멈춘 위치, 3×3 그림, 당첨 줄, 지급액) |
| `GET /api/roulette/state` | 잔액과 마지막 판 번호 |
| `POST /api/roulette/spins` `{requestId, bets:[{spot, amount}], expectedRoundNo}` | 룰렛 한 판. 여러 자리 합계를 차감하고 결과 숫자·자리별 지급을 한 번에 처리(자리: `"0"`~`"36"`, `RED`·`BLACK`·`ODD`·`EVEN`·`LOW`·`HIGH`·`DOZEN_1~3`·`COLUMN_1~3`) |
| `GET /api/sic-bo/state` | 잔액과 마지막 판 번호 |
| `POST /api/sic-bo/rolls` `{requestId, bets:[{spot, stake}], expectedRoundNo}` | 다이사이 한 판. 자리별 차감·주사위·결과·자리별 지급을 한 번에 처리(주사위 3개, 합계, 트리플 여부, 자리별 결과). 자리는 `BIG`·`TOTAL_10`·`PAIR_25` 같은 이름 |
| `GET /api/ultimate-holdem/state` | 잔액, 마지막 판 번호, 최근 판(진행 중이면 이어서 할 판. 딜러 카드·안 연 보드는 없음) |
| `POST /api/ultimate-holdem/rounds` `{requestId, ante, trips, expectedRoundNo}` | 얼티밋 홀덤 카드 받기. 앤티·블라인드(= 앤티)·트립스 차감 후 내 카드 2장 |
| `POST /api/ultimate-holdem/rounds/{roundId}/actions` `{requestId, action, expectedVersion}` | `PLAY_4X`·`PLAY_3X`(프리플롭), `PLAY_2X`(플롭), `PLAY_1X`·`FOLD`(리버), `CHECK`. 체크는 다음 카드를 열고, 플레이·폴드는 바로 정산(딜러 카드, 족보, 자리별 결과) |
| `GET /api/raccoon-hunt/state` | 잔액과 마지막 판 번호 |
| `POST /api/raccoon-hunt/rounds` `{requestId, cave, stake, expectedRoundNo}` | 너구리 찾기 한 판. 차감·동굴 결과·지급을 한 번에 처리(들어간 동굴·나온 동굴 1~3, WIN·LOSE, 맞히면 원금 포함 2.9배). `cave`는 1~3, `stake`는 100칩 이상 100 단위(최대 없음, 잔액까지) |
| `GET /api/video-poker/state` | 잔액, 마지막 판 번호, 최근 판(카드를 받고 아직 안 바꾼 판이면 이어서 할 5장) |
| `POST /api/video-poker/rounds` `{requestId, stake, expectedRoundNo}` | 비디오 포커 카드 받기. 판돈 차감 후 5장과 지금 족보를 돌려준다(남은 덱은 서버에만) |
| `POST /api/video-poker/rounds/{roundId}/draw` `{requestId, held:[0~4], expectedVersion}` | 남길 자리 외의 카드를 바꾸고 Jacks or Better 8/5 배당으로 바로 정산(최종 5장, 족보, 배수, 결과, 지급액) |
| `GET /api/hilo/rooms` · `POST /api/hilo/rooms` `{requestId, name}` · `GET /api/hilo/rooms/{roomId}` | 하이로우 방 목록 · 방 만들기 · 방 상태(세븐 포커 방 상태 + 선언 단계 `DECLARE`, 좌석별 로우 이름·선언 여부·선언(내 것, 정산 뒤 모두), 팟별 하이·로우·전부 몫) |
| `POST /api/hilo/rooms/{roomId}/join` · `/leave` · `/start` `{requestId}` | 세븐 포커와 같음(판 도중 나가면 베팅은 다이, 선언 중이면 하이) |
| `POST /api/hilo/rounds/{roundId}/choice` · `/actions` | 세븐 포커와 같은 초이스·베팅 행동 |
| `POST /api/hilo/rounds/{roundId}/declare` `{requestId, declaration}` | `HIGH`·`LOW`·`SWING` 선언(15초, 로우가 없으면 `HIGH`만). 오류 `DECLARE_CLOSED`·`ALREADY_DECLARED`·`NO_LOW_HAND`. 알림은 세븐 포커 WebSocket |
| `GET /api/holdem/rooms` | 열린 텍사스 홀덤 방 목록과 내가 앉은 방(`myRoomId`) |
| `POST /api/holdem/rooms` `{requestId, name}` · `GET /api/holdem/rooms/{roomId}` | 홀덤 방 만들기(만든 사람이 방장으로 앉음) · 방 상태(좌석, 최근 판: 보드, 버튼·블라인드 좌석, 차례·마감, 내 홀 카드, 내 행동과 레이즈 범위, 정산된 팟과 나눠 받은 몫) |
| `POST /api/holdem/rooms/{roomId}/join` · `/leave` · `/start` `{requestId}` | 앉기(잔액 2,000칩 이상) · 나가기(판 도중이면 내 차례에 폴드 후 판이 끝나면 일어남) · 방장이 판 시작 |
| `POST /api/holdem/rounds/{roundId}/actions` `{requestId, action, amount?, expectedVersion}` | `FOLD`·`CHECK`·`CALL`·`RAISE`(amount = 이번 라운드 총액)·`ALL_IN`. 알림은 세븐 포커 WebSocket(`/api/seven-poker/ws?roomId=N`)을 함께 씀 |
| `GET /api/seven-poker/rooms` | 열린 세븐 포커 방 목록과 내가 앉은 방(`myRoomId`) |
| `POST /api/seven-poker/rooms` `{requestId, name}` | 방 만들기(만든 사람이 1번 좌석·방장). 잔액 1,000칩 이상, 다른 방·진행 중인 게임 없음 |
| `GET /api/seven-poker/rooms/{roomId}` | 방 상태: 좌석, 최근 판(내 숨은 카드만 포함), 내 차례면 `myActions`(행동별 낼 칩), 차례 마감 `deadlineAt` |
| `POST /api/seven-poker/rooms/{roomId}/join` · `/leave` · `/start` `{requestId}` | 앉기(최대 4명) · 일어나기(판 도중이면 자기 차례에 다이 후 판이 끝나면) · 방장의 판 시작 |
| `POST /api/seven-poker/rounds/{roundId}/choice` `{requestId, discard, open}` | 처음 4장(0~3) 중 버릴 카드·공개할 카드 |
| `POST /api/seven-poker/rounds/{roundId}/actions` `{requestId, action, expectedVersion}` | `CHECK`·`BBING`·`CALL`·`DDADANG`·`QUARTER`·`HALF`·`FULL`·`DIE` |
| `GET /api/requests/{requestId}` | 처리된 요청의 저장된 결과. 같은 사용자의 요청이 처리 중이면 끝날 때까지 기다린 뒤 답한다. 404는 미처리. 저장된 결과는 7일만 남기며, 그 뒤 같은 요청 ID로 조회하거나 다시 보내면 409 `REQUEST_EXPIRED`(다시 처리하지 않음) |

`requestId`는 클라이언트가 만든 UUID입니다. 같은 ID로 같은 본문을 다시 보내면 저장된 결과를 받고, 다른 본문이면 409 `REQUEST_CONFLICT`입니다. 응답이 끊기면 새 ID로 재시도하지 말고 같은 ID로 다시 보내거나 조회합니다. `expectedRoundNo`는 클라이언트가 아는 마지막 판 번호(처음이면 0)이며, 다르면 409 `STALE_STATE`입니다.

블랙잭 응답의 `version`은 행동마다 1씩 오르며 다음 행동에 `expectedVersion`으로 보냅니다. 다르면 409 `STALE_STATE`, 지금 할 수 없는 행동은 409 `ACTION_NOT_ALLOWED`, 끝난 판은 409 `ROUND_FINISHED`, 진행 중인 판이 있는데 새로 시작하면 409 `ROUND_IN_PROGRESS`입니다. 숨은 딜러 카드와 남은 카드는 응답에 넣지 않으며 `allowedActions`가 지금 가능한 행동입니다. 마지막 행동 뒤 3시간이 지난 판은 다음 상태 조회·새 판 시작·충전 요청 때 보험 거절과 남은 손 스탠드로 끝나 평소처럼 정산됩니다(그 전에 온 행동은 그대로 처리).

세븐 포커는 방에 2명 이상 앉으면 방장이 첫 판을 시작하고, 이후에는 판이 끝나고 5초 뒤 서버가 다음 판을 자동으로 시작합니다. 앤티·베팅 칩은 잔액에서 바로 빠지고, 정산 때 팟마다 5% 수수료를 뗀 금액이 들어옵니다. 베팅 20초·초이스 15초가 지나면 서버가 체크(안 되면 다이)·자동 초이스로 처리하며, 시간 초과된 사람은 판이 끝난 뒤 자리 비움이 되고 다음 판 전까지 방을 다시 조회하지 않으면 자리에서 일어납니다. 방에 앉아 있는 동안에는 다른 게임을 시작할 수 없습니다(409 `SEATED_IN_SEVEN_POKER`). 다른 사람의 행동은 WebSocket `GET /api/seven-poker/ws?roomId=<방 번호>`(roomId 없으면 로비)로 "바뀜" 알림(`{"type":"room-changed","roomId":N}`·`{"type":"rooms-changed"}`)을 받아 방 상태를 HTTP로 다시 조회합니다. 알림에는 카드·칩을 넣지 않고, DB 커밋 뒤에만 보냅니다. 로그인 세션이 있어야 연결되며(없으면 401) 같은 출처만 허용합니다. 연결이 끊기면 화면이 1·2·5·10초 간격으로 다시 붙고 붙을 때마다 전체 상태를 다시 읽습니다. 연결은 서버 1대의 메모리에만 있습니다. 방 화면의 VOICE PLAY에서는 "체크·삥·콜·따당·쿼터·하프·풀·다이"와 "첫 번째 버리고 세 번째 공개" 같은 초이스를 말할 수 있습니다. 행동은 서버가 허락한 행동이고 말하는 동안 판이 바뀌지 않았을 때만 버튼과 같은 요청으로 보냅니다.

같은 브라우저에서 두 사용자로 시험하려면 `http://localhost:5173`과 `http://127.0.0.1:5173`처럼 다른 주소(쿠키가 따로 저장됨)나 시크릿 창을 씁니다.

## 관리자 페이지

관리자로 로그인한 뒤 상단 **관리자** 메뉴 또는 `#/admin`으로 들어갑니다. 대시보드(한국 시간), 회원 검색·상세, 게임 베팅 기록, 칩 거래를 25개 단위로 조회합니다. 기간·회원 번호·게임 필터를 사용할 수 있습니다. 비밀번호 해시·세션·숨겨진 카드 정보는 관리자 응답에도 포함하지 않습니다.

`V7__admin_console.sql`은 기존 회원과 신규 가입자 모두 `USER`로 둡니다. 최초 관리자는 가입한 기존 계정을 운영자가 지정합니다. 첫 가입자를 자동 승격하거나 가입 요청의 role을 허용하지 않습니다. 권한은 관리자 API 요청마다 DB에서 확인하므로 회수·탈퇴가 즉시 반영됩니다.

```powershell
# V7이 적용된 로컬 DB에서 실행. 기존 활성 계정이어야 합니다.
./scripts/grant-local-admin.ps1 -LoginId yoonsung157
# OneDrive 클론 PC의 로컬 실행 설정(backend-scratch)은 public 대신 아래 스키마를 씁니다.
./scripts/grant-local-admin.ps1 -LoginId yoonsung157 -Schema vd_local_check
```

2026-11-02 로컬 미리보기의 `yoonsung157`에 권한을 적용했습니다. 기존 로그인 세션이면 페이지를 새로고침하면 됩니다. 운영 서버는 2026-11-02 V7을 배포하고 `yoonsung157`을 ADMIN으로 지정했습니다. 다른 계정은 DB 운영자가 SQL 트랜잭션으로 해당 활성 계정의 role을 ADMIN으로 지정하고 결과를 확인합니다. 로컬 스크립트는 운영 서버에 접속하지 않습니다.

관리자 API는 모두 `/api/admin` 아래이고 요청마다 DB에서 ADMIN인지 확인합니다: `GET /dashboard`, `GET /users`·`/users/{id}`, `GET /transactions`·`/games`, `POST /users/{id}/balance`·`/status`·`/top-up-bonus`, `GET`·`POST /messages`, `GET /inquiries`·`POST /inquiries/{id}/answer`·`/ignore`, `GET /error-reports`·`/error-reports/{id}/images/{position}`·`POST /error-reports/{id}/resolve`.

회원 잔액 수정은 회원 상세에서 **변경 후 잔액**(0~1,000,000,000,000 정수), **사유**(5~300자), 확인 체크를 입력합니다. 100칩 단위 제한은 적용하지 않습니다. 수정 전 잔액이 달라지면 재조회해야 하며, 정지·탈퇴 계정·미정산 게임·포커 착석 중에는 수정할 수 없습니다.

회원 정지·탈퇴 처리는 회원 상세 **회원 상태**에서 사유(5~300자)를 쓰고 버튼을 두 번 눌러 확정합니다(`POST /api/admin/users/{id}/status` `{requestId, status: SUSPENDED|ACTIVE|WITHDRAWN, reason}`). 정지하면 그 회원의 로그인 세션이 모두 끝나고, 로그인하면 비밀번호가 맞을 때 정지 안내(423 `ACCOUNT_SUSPENDED`)를 받습니다. 정지는 풀 수 있고 탈퇴는 되돌리지 않습니다. 관리자 계정과 자기 계정은 대상이 아니며, 진행 중인 판이나 포커 자리가 있으면 바꾸지 않습니다(방치된 판은 먼저 끝냄). 내역은 `admin_status_audits`(`V22__member_suspension.sql`), 회원 상세에 마지막 변경의 사유·관리자가 나옵니다.

무료 충전 횟수는 회원 상세 **무료 충전 횟수**에서 오늘 쓴 횟수/한도를 보고, 그 회원에게 오늘(한국 시간)만 1~20번을 사유와 함께 더 줄 수 있습니다(`POST /api/admin/users/{id}/top-up-bonus` `{requestId, extra, reason}`, 응답 `usedToday`·`limitToday`). 여러 번 주면 더해지고 0시에 기본 4번으로 돌아갑니다. 내역은 `admin_top_up_grants`(`V29__top_up_bonus.sql`).

로비(`#/`)의 게임은 분류(카드·머신·테이블·멀티플레이)별로 이름만 담은 작은 칸을 여러 줄로 놓습니다(PC는 한 줄에 여러 칸, 휴대폰은 세 칸이고 영문 이름은 감춤). 규칙 설명은 각 게임의 도움말에 있습니다. 로그인하면 맨 위에 **최근 플레이한 게임**이 최대 4개 나옵니다(`GET /api/me/recent-games`, `[{game, lastPlayedAt}]`, 게임마다 마지막으로 건 시각 — 포커처럼 베팅 줄이 없는 게임은 자리에 앉은 시각 — 의 최근 순). 아직 플레이한 게임이 없으면 줄을 감춥니다.

로비(`#/`)에는 칩 랭킹 상위 3명이 나옵니다(`GET /api/ranking`, 로그인 없이 공개, `{items:[{rank, nickname, balance}]}`). 관리자와 정지·탈퇴 회원은 빼고, 잔액이 같으면 먼저 가입한 회원이 위입니다.

게임 기록 탭은 줄마다 **당시 잔액**(그 베팅이 끝났을 때, 즉 그 베팅의 마지막 칩 거래 직후 잔액. 진행 중이면 지금까지)과 **베팅 위치 / 결과**(예: 뱅커 / 이김, 룰렛은 "빨강 1,000 · 17번 500")를 보여 줍니다.

수정 결과는 회원 잔액·`ADMIN_ADJUSTMENT` 칩 거래·`admin_balance_audits`(관리자·대상·전후 잔액·사유)·중복 방지 요청 기록에 한 트랜잭션으로 저장됩니다. 같은 요청 ID와 본문은 재전송해도 한 번만 적용됩니다. 네트워크 결과가 불명확하면 **같은 요청 확인·재시도**로 확인합니다. 칩 거래의 관리자·사유 열에서 감사 내용을 조회합니다. 기록은 API로 덮어쓰지 않습니다.

관리자 수정 거래는 `action_requests.user_id`가 관리자, `chip_transactions.user_id`가 대상 회원이며 감사 기록이 둘을 연결합니다. 일반 게임 거래와 달리 두 user_id가 다르다는 점을 기록 조회·추가 기능에서 유지해야 합니다.

### 메시지·칩 보내기

관리자 페이지 **메시지 보내기** 탭(확인 체크 없이 바로 보냄)(또는 회원 상세의 **메시지 보내기**)에서 회원 한 명이나 지금 활성인 회원 전체에게 제목(1~60자)·내용(1~1,000자)과 칩(0~10,000,000, 0이면 메시지만)을 보냅니다(`POST /api/admin/messages` `{requestId, userId|null, title, body, chips}`, `userId`가 null이면 전체). 보낸 목록(`GET /api/admin/messages`)에서 받은 사람 수·읽음·받기 수를 봅니다. 칩은 보낼 때가 아니라 회원이 상단 ✉ 메시지함에서 메시지를 골라 목록 왼쪽에 열린 내용의 **받기**를 눌러야 잔액에 들어가고, 칩 거래에는 `MESSAGE_GIFT`(사유=메시지 제목, 관리자=보낸 사람)로 남습니다. 전체 발송 뒤 가입한 회원은 그 메시지를 받지 않습니다. 저장 구조는 `V8__admin_messages.sql`(`admin_messages`, `user_messages`)입니다.

### 문의함

회원은 마이페이지(`#/my`) **문의하기**에서 문의를 남기고 아래 **내 문의**에서 상태와 답변을 봅니다. 관리자 페이지 **문의함** 탭에서 답변 대기(오래된 순)·답변 완료·닫음(무시)·전체로 보고(`GET /api/admin/inquiries?status=OPEN|ANSWERED|IGNORED|ALL&page=`, 25개씩), 문의마다 답을 쓰거나 고칩니다(`POST /api/admin/inquiries/{id}/answer` `{requestId, answer}`, 1~1,000자). 답하면 그 회원 메시지함에 칩 없는 메시지("문의 답변: 제목", 고치면 "문의 답변 수정: 제목")가 갑니다. 탈퇴한 회원에게는 답변만 남기고 메시지는 보내지 않습니다. 답할 필요 없는 문의는 **답변 없이 닫기(무시)**로 닫습니다(`POST /api/admin/inquiries/{id}/ignore` `{requestId, ignored}`, `false`면 다시 열기). 닫은 문의는 알림 없이 답변 대기에서 빠지고 회원의 대기 개수(최대 3개)에도 세지 않으며, 회원 화면에는 "닫힘"으로 보입니다. 닫은 뒤에 답하면 답변 완료가 됩니다(`V21__inquiry_ignore.sql`). 대시보드에 답변 대기 문의 수가 나옵니다. 저장 구조는 `V15__add_inquiries.sql`(`inquiries`)입니다.

**공지 띠**: 관리자 페이지 **공지** 탭에서 공지 한 줄(1~200자)과 보여 줄 기간(시작은 비우면 지금, 끝까지 30일 이내)을 정해 올립니다(`POST /api/admin/notices` `{requestId, body, startsAt?, endsAt}`, 시각은 시간대가 붙은 ISO 문자열). 기간 안이고 내리지 않은 공지 중 가장 늦게 시작한 하나가 모든 화면 맨 위에 띠로 보입니다(로그인 전에도, `GET /api/notice` 공개, `{notice: {id, body, startsAt, endsAt} | null}`). 화면은 열 때·5분마다·서버가 돌아왔을 때 다시 읽고, 회원이 ×로 닫으면 그 공지 번호를 브라우저에 적어 같은 공지는 다시 안 띄웁니다. 최근 20개는 `GET /api/admin/notices`, 내리기는 `POST /api/admin/notices/{id}/close` `{requestId}`(누가 언제 올리고 내렸는지 남김). 저장 구조는 `V46__add_site_notices.sql`(`site_notices`)입니다.

### 상점

상단·로비의 **상점**(`#/shop`)에서 카드 뒷면 무늬(너구리 기본, 네온 그리드·로열 레드·미드나잇 스타 30,000, 골드 클래식 40,000칩)와 딜러 캐릭터(기본 너구리, 민트·핑크·골드 30,000칩, 펭귄 65,000칩, 원숭이 100,000칩), 내 캐릭터(누더기 너구리 기본, 후드 너구리 100,000칩, 왕 너구리 250,000칩, 누더기 원숭이 65,000칩, 모자 원숭이 100,000칩, 왕 원숭이 250,000칩)를 미리보기로 보고 한 번 더 확인한 뒤 칩으로 삽니다. 산 상품은 영구 소장이고 종류마다 하나를 **착용**합니다. 착용한 뒷면은 바카라·블랙잭·세븐 포커·비디오 포커·드래곤 타이거의 카드 뒷면에, 딜러는 바카라·블랙잭 딜러에 내 화면에서만 보입니다. 화면 적용은 `main`의 `data-card-back`·`data-dealer` 속성에 맞춘 CSS 변수(`--card-back-*`, `--dealer-filter`)로 하므로 게임 코드는 건드리지 않습니다. 색만 바꾼 너구리 3종은 같은 그림에 CSS 필터를 씌우고, 펭귄은 사용자가 준 사진에서 배경·테이블을 떼어 낸 투명 그림(`shared/assets/penguin-dealer.webp`)입니다. 딜러마다 쓸 그림은 `shared/ui/dealerArt.ts`가 고릅니다. 구매는 칩 거래 `SHOP_PURCHASE`(관리자 칩 거래 탭의 "상점 구매", 사유=상품 이름)로 남습니다. 저장 구조는 `V16__add_shop.sql`(`shop_items`, `user_items`, `users.card_back`·`dealer`)과 `V17__add_penguin_dealer.sql`(펭귄 상품)이고, 상품을 늘릴 때는 새 마이그레이션으로 `shop_items`에 넣고 CSS에 같은 ID의 규칙을 더합니다. 가격은 반복 마이그레이션 `R__shop_prices.sql` 한 곳에서 정합니다(파일을 고치면 다음 배포 때 다시 돌아 가격이 바뀜, 버전 번호를 쓰지 않아 다른 작업의 V 번호와 엉키지 않음). 가격을 바꿔도 이미 산 상품은 그대로 소장합니다. 내 캐릭터(`V24__add_avatars.sql`, `users.avatar`)는 세븐 포커·멀티 텍사스 홀덤·하이로우 방 상태의 자리마다 `avatar`로 실려 같은 테이블의 모두에게 보입니다(그림은 `shared/ui/avatarArt.ts`, 자리 표시는 `shared/ui/SeatAvatar.tsx`, 판에서 접은 자리는 흐리게). 닉네임 테두리(`V39__add_name_frames.sql`, `users.name_frame`: 테두리 없음 기본, 은빛 40,000, 금빛 65,000, 네온 100,000, 라벤더 40,000, 페리윙클 65,000, 트와일라잇 100,000, 무지개 190,000칩)는 로그인 정보(`nameFrame`)·멀티 자리·채팅 메시지·크래시 참가자·로비 랭킹 응답에 실려 상단 닉네임, 세븐 포커·홀덤·하이로우 자리, 게임 채팅, 크래시 이번 판 목록, 칩 랭킹에서 모두에게 보입니다. 표시는 `shared/ui/NameTag.tsx`의 `data-name-frame` 속성과 CSS(`.name-tag[data-name-frame=…]`)로 하고, 테두리 글자는 모두 흰색입니다. 닉네임 색깔(`V44__add_name_colors.sql`, `users.name_color`: 기본(색 그대로) 무료, 시안·라임 30,000, 핑크 40,000, 골드 65,000, 라벤더·페리윙클 30,000, 트와일라잇 65,000, 무지개 125,000칩, 연보라·청보라 계열은 `V47__add_lavender_name_styles.sql`)은 테두리와 같은 응답에 `nameColor`로 실려 같은 곳에서 모두에게 보이고, `NameTag`의 안쪽 글자(`.name-text[data-name-color=…]`)에 입혀 테두리와 따로 고릅니다. 무지개·트와일라잇 테두리·글자는 움직임 줄이기 설정이면 멈춥니다. 테이블 바닥(`V43__add_table_felts.sql`, `users.table_felt`: 기본 네온 무료, 카지노 그린·네온 퍼플 30,000, 레드 벨벳·미드나잇 블루 40,000, 블랙 마블 65,000칩)은 로그인 정보(`tableFelt`)로 `main`의 `data-table-felt`에 실려, 그에 맞춘 CSS 변수(`--felt-bg`·`--felt-border`)가 바카라·블랙잭·드래곤 타이거·얼티밋 홀덤·텍사스 홀덤 바닥(`.felt`·`.dt-felt`)과 세븐 포커·하이로우 팟 칸(`.poker-pot`)을 내 화면에서만 바꿉니다(비디오 포커 제외).

### 친구와 같이 하기

상단 **친구**(`#/friends`, 로그인한 회원)에서 닉네임 앞부분으로 회원을 찾아 친구 요청을 보내고, 받은 요청을 수락·거절하고, 친구를 지웁니다. 상대가 이미 나에게 요청해 두었으면 요청 버튼이 바로 수락이 됩니다. 친구·보낸·받은 요청을 합쳐 100명까지입니다. 친구 목록에는 접속 중(최근 2분 안에 화면을 열어 둔 사람)과 지금 앉아 있는 멀티 방(세븐 포커·하이로우·텍사스 홀덤, 누르면 그 방으로)이 보입니다.

친구 줄의 **세븐 포커·하이로우·텍사스 홀덤 초대**로 같이 하자고 보내면, 친구 화면 아래(휴대폰은 위)에 "OO님이 … 같이 하자고 해요" 알림이 뜹니다(초대는 3분 동안, 같은 친구에게는 하나만 — 다시 보내면 게임만 바뀜). 친구가 **수락**하면 서버가 보낸 사람이 방장인 방("보낸 사람 & 받은 사람")을 만들고 둘을 앉혀, 받은 사람은 바로 그 방으로 가고 보낸 사람도 다음 확인 때(15초 안) 그 방으로 옮겨집니다. 어느 한쪽이 앉을 수 없으면(칩 부족, 이미 다른 포커 방에 앉아 있음 등) 방을 만들지 않고 이유를 보여 주며 초대는 남습니다. 상단 배지는 받은 친구 요청과 초대 수입니다. 화면은 15초마다 `GET /api/friends/pulse`로 알림을 받고(이때 접속 시각도 남김), 하루 지난 초대는 한 시간마다 기록 정리가 지웁니다. 저장 구조는 `V41__add_friends.sql`(`friendships`, `game_invites`, `users.last_seen_at`)입니다.

### 기록 보관

계속 쌓이는 기록은 서버가 한 시간마다 정리합니다(`common/RecordCleanup`·`RecordCleanupService`, 채팅은 `chat/ChatCleanup`). 칩 거래·베팅이 있는 판·회원·관리자 기록처럼 잔액과 맞춰 볼 기록은 지우지 않습니다.

| 기록 | 보관 |
| --- | --- |
| 게임 채팅 | 하루. 하루 지난 메시지는 보이지 않고 지워짐(관리자가 지운 것 포함) |
| 처리한 오류 신고의 사진 | 처리 30일 뒤 사진만 지움(신고 글·처리 기록은 남김). 처리 전 신고는 그대로 |
| 요청 기록(`action_requests`) | 줄은 칩 거래 등이 참조해 영구 보관, 저장된 응답만 7일 뒤 비움(`REQUEST_EXPIRED`) |
| 바카라·드래곤 타이거·크래시·너구리 경주의 베팅 없는 판 | 끝나고 하루 뒤 지움(테이블이 가리키는 지금 판은 남김) |

## 검증 명령

```powershell
cd frontend
npm run build
npm test
```

프론트 테스트는 대부분 순수 함수 시험이고, 화면 컴포넌트 시험(`*.test.tsx`, 예: 공통 음성 칸 `features/voice/GameVoice.test.tsx`)은 파일 맨 위 `// @vitest-environment jsdom`으로 jsdom에서 Testing Library로 돕니다. 둘 다 개발 의존성이라 운영 번들에는 들어가지 않습니다.

```powershell
cd backend
./mvnw.cmd verify
```

`JAVA_HOME`이 Java 21이 아니면 `release version 21 not supported`로 실패합니다. 기본 클론의 `.tools/jdk21/jdk-21*`을 지정합니다(git worktree에서도 기본 클론의 경로를 씁니다).

백엔드 컨텍스트 테스트는 `skeleton` 프로필을 사용하므로 실제 PostgreSQL 통합 테스트가 아닙니다. 실제 연결 검증은 `local-db.ps1 verify`와 기본 프로필 실행 후 `/actuator/health`, Flyway 로그·이력 테이블을 확인합니다.

### DB 스키마·제약 통합 테스트

`CoreSchemaMigrationTest`는 Flyway 마이그레이션을 실제 PostgreSQL에 적용하고 잔액·중복 요청·중복 지급 등의 제약을 확인합니다. `BaccaratRoundIntegrationTest`는 dev 프로필 앱 전체를 같은 방식의 임시 스키마에 띄워 게임 시작·충전 트랜잭션, 재전송, 동시 요청, 롤백을 확인합니다. `SlotSpinIntegrationTest`는 같은 방식으로 슬롯 스핀의 차감·지급·결과 저장과 재전송·거절을 확인하고, `SlotMachineTest`는 32³ 모든 멈춤 위치를 세어 환수율(96.44%)을 검증합니다. 룰렛도 `RouletteSpinIntegrationTest`(차감·지급·결과 저장·재전송·거절)와 `RouletteWheelTest`(모든 자리의 37칸 환수율 36/37)로 같은 방식을 확인합니다. 다이사이는 `SicBoRollIntegrationTest`(자리별 차감·지급·결과 저장·재전송·거절)와 `SicBoGameTest`(216가지 전체로 52개 자리의 환수율이 표준표와 같음)로 확인합니다. 텍사스 홀덤은 `HoldemIntegrationTest`(블라인드·쇼다운 정산·팟 나누기·레이즈 반환·버튼 이동·사이드 팟·시간 초과·나가기·포커 방 중복 착석 막기)와 `HoldemRoundTest`(블라인드 순서·BB 옵션·레이즈 규칙·올인 런아웃·남는 칩)로 확인합니다. 얼티밋 홀덤은 `UltimateHoldemIntegrationTest`(받기 차감·체크·플레이·폴드 정산·재전송·방치 판 폴드)와 `UltimateHoldemRulesTest`(딜러 자격·블라인드·트립스 배당), `StandardHandTest`(5장 2,598,960가지 족보 수 전수 확인·키커·무승부)로 확인합니다. 드래곤 타이거는 `DragonTigerRoundIntegrationTest`(자리별 차감·지급·타이 절반 반환·결과 저장·재전송·거절)와 `DragonTigerGameTest`(8덱 모든 경우의 수로 자리별 환수율이 배당표와 같음)로 확인합니다. 너구리 찾기는 `RaccoonHuntRoundIntegrationTest`(차감·지급·결과 저장·재전송·거절)와 `RaccoonHuntGameTest`(2.9배 지급·환수율 96.7%·동굴 무작위)로 확인합니다. 비디오 포커는 `VideoPokerIntegrationTest`(받기 차감·바꾸기 정산·재전송·거절·방치 판 자동 정산)와 `VideoPokerRulesTest`(족보 판정·8/5 배당)로 확인합니다. 그 밖에 블랙잭(`BlackjackIntegrationTest`), 세븐 포커(`SevenPokerIntegrationTest`·`SevenPokerSocketIntegrationTest`), 하이로우(`HiLoIntegrationTest`), 공유 테이블(`LiveTableIntegrationTest`), 너구리 크래시(`CrashIntegrationTest`), 너구리 경주(`RaceIntegrationTest`), 스퀴즈(`SqueezeIntegrationTest`), 회원·관리자·메시지·문의·상점·채팅·오류 신고·랭킹·최근 게임·충전 추가·회원 정지(`*ApiTest`), 기록 정리(`RecordCleanupTest`)도 같은 방식입니다. 개발 DB `voicedeal`이 아닌 별도 `voicedeal_test` DB에 매번 임시 스키마를 만들고 끝나면 그 스키마만 삭제합니다. `TEST_DB_URL`이 없으면 건너뛰므로 DB 없이도 `verify`는 통과합니다.

```powershell
./scripts/local-db.ps1 test-db
./scripts/local-db.ps1 test-env
cd backend
./mvnw.cmd verify
```

`test-db`는 처음 한 번 테스트 DB를 만들며 기존 DB는 그대로 둡니다. `test-env`는 `env`와 마찬가지로 현재 PowerShell 프로세스에만 환경변수를 설정합니다.

새 통합 테스트는 임시 스키마를 직접 만들지 않고 `support/TestSchema`를 씁니다. `TestSchema.create("약어")`로 `vd_<약어>_<32자리>` 이름을 만들고, `@DynamicPropertySource`에서 `register(registry)`(접속·Flyway·예약 작업 끄기), 끝날 때 `drop()`을 부릅니다. 앱 전체를 한 스키마에 같이 띄워도 되면 `PostgresIntegrationTest`를 상속합니다.

작업용 Java와 Maven 다운로드·캐시는 `.tools/`에 둘 수 있으며 Git에 포함하지 않습니다. 이 폴더는 재현에 필수인 소스가 아니므로 다른 환경에서는 Java 21을 별도로 준비합니다.

## 배포 — AWS EC2 (서울)

EC2 서버 한 대(서울 `ap-northeast-2`, t4g.small 2GB ARM, Ubuntu 24.04)에 Caddy(HTTPS·프론트 정적 파일), Spring Boot(`/api`), PostgreSQL 18을 함께 올립니다. 2026-11-07까지는 Lightsail 시드니였고, 서버 파일 `infra/lightsail/`과 로컬 배포 스크립트 `scripts/deploy-lightsail.ps1`은 이름만 그대로입니다(Ubuntu에 SSH로 설치하는 방식이라 EC2에서도 같게 동작).

### 1. AWS에서 직접 준비할 것

1. AWS 계정에 결제 수단을 등록하고 **유료 플랜**으로 씁니다. 무료 플랜은 시드니 등 일부 리전만 열립니다.
   - 유료 플랜이어도 리전이 막히면("explicit deny in a service control policy") 관리 계정의 AWS Organizations → 정책 → 서비스 제어 정책 `AdvancedModeRegionRestrictionSecurityControlPolicy`를 엽니다. 그 안 `RegionFloor`의 `aws:RequestedRegion` 목록에 `ap-northeast-2`가 있어야 합니다. 2026-11-07에 직접 넣었고, AWS 쪽 "고급 모드" 설정이 바뀌면 다시 빠질 수 있습니다.
2. EC2(서울) → **키 페어** 생성: ED25519, `.pem`.
3. **인스턴스 시작**: Ubuntu Server 24.04 LTS **64비트(Arm)** → **t4g.small** → 위 키 페어 → 스토리지 gp3 30GiB → 고급 세부 정보의 크레딧 사양 **표준**(CPU를 많이 써도 추가 요금 없이 느려지기만 함).
4. 보안 그룹: SSH 22는 **내 IP만**(통신사 IP가 바뀌면 이 규칙만 고침, 배포하는 PC마다 추가), HTTP 80·HTTPS 443은 전체. 80은 인증서 발급과 HTTPS 리디렉션에 필요합니다.
5. **탄력적 IP**를 할당해 바로 인스턴스에 연결합니다. 연결 안 된 탄력적 IP도 요금이 나옵니다.
6. Budgets에 월 예산 알림을 겁니다. 정액인 Lightsail과 달리 인스턴스·디스크·공인 IPv4를 따로 받습니다(약 $21~22/월).
7. 내려받은 키(`.pem`)는 저장소 밖(`%USERPROFILE%/.ssh`)에 두고 본인만 읽을 수 있게 합니다.

```powershell
icacls "$env:USERPROFILE\.ssh\voicedeal-ec2-seoul.pem" /inheritance:r /grant:r "$($env:USERNAME):R"
```

### 2. 배포 설정

저장소 루트에 `.env.deploy`를 만듭니다(Git 제외). 도메인을 비워 두면 탄력적 IP로 `1-2-3-4.sslip.io` 형태의 무료 주소를 만들어 정식 HTTPS 인증서를 받습니다.

```text
VOICEDEAL_DEPLOY_HOST=탄력적 IP
VOICEDEAL_DEPLOY_KEY=C:\Users\<이름>\.ssh\voicedeal-ec2-seoul.pem
VOICEDEAL_DOMAIN=
```

### 3. 서버 준비(처음 한 번)와 배포

```powershell
./scripts/deploy-lightsail.ps1 setup
./scripts/deploy-lightsail.ps1 deploy
```

- `setup`: 스왑 1GB, rclone, Java 21, PostgreSQL 18(PGDG), Caddy 설치, DB 계정·DB 생성, Caddy·systemd·백업 cron 설치, 서버 방화벽(ufw: SSH·80·443만 허용, SSH를 먼저 열고 켬). DB 비밀번호는 서버에서 무작위로 만들어 `/etc/voicedeal/voicedeal.env`(root 전용)에만 저장합니다. 다시 실행해도 기존 DB와 비밀번호를 덮어쓰지 않습니다.
- `deploy`: 설치된 프론트 패키지가 `package-lock.json`과 다르면 `npm ci`(같으면 다른 작업 폴더가 함께 쓰는 `node_modules`를 건드리지 않음), 프론트 빌드·테스트, 백엔드 `package`(테스트 포함. 로컬 테스트 DB를 켜고 `TEST_DB_URL`을 직접 설정하므로 DB 통합 테스트도 항상 돈다) → jar와 `web/` 업로드 → 서버 안에 배포 직전 DB 덤프(`/var/backups/voicedeal/predeploy-<시각>.dump`, 최근 3개, 덤프가 실패하면 배포하지 않음) → 이전 버전 보관 후 교체·재시작 → 서버 내부 health UP 확인 → `https://도메인/api/health` 확인. 서버에서 health UP이 되지 않거나 파일을 바꾸는 중에 실패하면 자동으로 이전 버전으로 되돌립니다. 되돌리기는 앱 파일만이고 DB는 그대로라, 새 버전에 DB 마이그레이션이 있었다면 옛 앱과 맞지 않을 수 있습니다. 그때 쓸 배포 직전 덤프 경로를 함께 알려 줍니다(아래 "복원"의 `pg_restore`로 되돌리면 그 뒤 기록은 사라짐). 공개 주소 확인은 10초 간격으로 네 번까지 하고, 그래도 실패하면 새 버전은 서버에서 UP인 채 두고 `status`·`rollback` 안내와 함께 멈춥니다.
- 응답 헤더: Caddy가 HSTS·`nosniff`·Referrer·Permissions 정책과 함께 `X-Frame-Options: DENY`·`Content-Security-Policy: frame-ancestors 'none'`을 붙여 다른 사이트가 화면을 iframe으로 넣지 못하게 합니다.
- 앱은 힙이 모자라면 끝나서 systemd가 다시 띄우고(`-XX:+ExitOnOutOfMemoryError`, `Restart=always`), 서버 메모리가 모자라면 운영체제가 PostgreSQL보다 앱을 먼저 끕니다(`OOMScoreAdjust=300`).
- Caddy 설정(`infra/lightsail/Caddyfile`), systemd 서비스(`voicedeal.service`), 서버 스크립트(`install-release.sh`·`backup.sh`·`restore-test.sh`), cron·logrotate는 `deploy`가 아니라 `setup`이 설치한다. 바꿨으면 `setup`을 다시 실행해야 서버에 반영된다(기존 DB·비밀번호는 덮어쓰지 않음).
- `/api` 요청 본문은 Caddy가 10MB로 막는다(넘으면 413). Spring은 JSON 본문 크기를 제한하지 않아, 막지 않으면 큰 요청 하나로 512MB 힙이 찰 수 있다. 가장 큰 정상 요청은 오류 신고 사진 3장(약 6MB)이다.
- 예약 작업(공유 판·포커 시간 처리·정리)은 스레드 3개를 나눠 쓴다(`spring.task.scheduling.pool.size=3`). 한 시간마다 도는 기록 정리가 길어져도 판 진행이 멈추지 않는다.
- `error-reports`: 운영 DB의 처리 전 오류 신고를 최근 순으로 한 줄에 하나씩 JSON으로 출력합니다(읽기 전용, `-Limit 20` 기본, `-All`이면 처리 완료 포함). 개발 도구(Claude Code 등)가 회원 신고와 함께 온 화면 오류를 읽을 때 씁니다. 처리한 신고의 사진은 처리 30일 뒤 지워집니다. `image_count`가 있으면 `error-report-images -ReportId <번호>`로 그 신고의 사진을 내 PC 임시 폴더(`-OutDir`로 바꿀 수 있음)에 받습니다(읽기 전용).
- `status`: 서비스 상태·health·디스크·메모리 확인. `rollback`: 직전 버전으로 되돌리기. `package`: 업로드 없이 `backend/target/release`만 만듭니다.
- 안전장치(여러 세션이 동시에 작업하므로): `deploy`는 빌드 전에 `git fetch`로 확인해 ① 커밋 안 된 변경(추적 파일 전체, `frontend`·`backend`·`infra`·`scripts` 아래 새 파일)이 있거나 ② 현재 커밋이 `origin/main`과 다르면 멈춥니다. `deploy`·`rollback`은 서버의 `/run/lock/voicedeal-deploy` 잠금을 잡고 끝나면(실패해도) 풉니다. 다른 배포가 진행 중이면 누가·언제 잡았는지 보여 주고 멈춥니다. 중단된 배포로 잠금이 남으면 `./scripts/deploy-lightsail.ps1 unlock`으로 풉니다(서버를 재부팅해도 풀립니다).
- git worktree에서 실행하면 `.env.deploy`와 `.tools/jdk21`은 원래 클론에서 찾습니다. 새 worktree에는 `node_modules`가 없으므로 먼저 `npm --prefix frontend ci`를 실행합니다.

DB 덤프는 매일 03:00(KST) `/var/backups/voicedeal`에 7일치 보관하고, AES-256으로 암호화한 사본을 Google Drive `voicedeal-backups` 폴더에 30일치 올립니다(`backup.sh`, 서버의 rclone). 서버가 통째로 사라져도 Drive 사본으로 복원할 수 있습니다. 새 DB 마이그레이션이 든 배포 전에는 서버에서 `sudo /usr/local/bin/voicedeal-backup`으로 한 번 더 백업합니다(완료 줄에 파일 경로가 나옵니다).

#### 서버 밖 백업(Google Drive)

- Drive 연결은 서버 `/etc/voicedeal/rclone.conf`(root 전용, rclone 원격 이름 `gdrive`, 권한 `drive.file` — rclone이 만든 파일만 다룸)에 있습니다. 처음 연결하거나 다시 연결할 때는 PC에서 SSH 터널(`ssh -L 53682:127.0.0.1:53682 ...`)을 연 채 서버에서 `sudo rclone config create gdrive drive scope=drive.file config_is_local=true --config /etc/voicedeal/rclone.conf`를 실행하고, 나온 `http://127.0.0.1:53682/auth?...` 주소를 PC 브라우저에서 열어 Google 계정으로 허용합니다.
- 암호화 비밀문구는 서버 `/etc/voicedeal/backup.pass`(root 전용, `setup`이 처음 한 번 만듦)입니다. **서버를 잃으면 이 문구 없이는 Drive 사본을 풀 수 없으므로** 사본을 비밀번호 관리자 등 서버 밖에 보관합니다. 비밀문구를 바꾸면 예전 백업을 풀 수 없습니다.
- 연결이나 비밀문구가 없으면 서버 보관만 하고, Drive 올리기가 실패해도 서버 보관은 남습니다. 덤프 자체가 실패하거나 덤프가 비었거나 깨졌으면(`pg_restore --list`로 검사) 그 자리에서 FAILED를 남깁니다. 결과는 `/var/log/voicedeal-backup.log`(주마다 돌려 8주치)에 남고, 마지막 결과(시도·성공 시각, OK·FAILED·SKIPPED)는 `/var/lib/voicedeal/backup-status`에 남아 관리자 대시보드 맨 위에 보입니다. 마지막 성공이 26시간을 넘으면 결과와 관계없이 "하루 넘게 없음" 경고가 뜹니다(파일 위치는 `app.backup-status-file`로 바꿀 수 있음).
- 복원: Drive에서 `voicedeal-<시각>.dump.enc`를 내려받아 `openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass file:<비밀문구 파일> -in <파일>.dump.enc -out restore.dump`(Windows는 Git에 든 openssl)로 풀고, 빈 DB에 `pg_restore --no-owner --no-privileges -d <DB> restore.dump`로 넣습니다. 풀어 둔 덤프(`*.dump`)는 회원 정보가 든 파일이므로 저장소 폴더가 아닌 임시 폴더에서 다룹니다.
- 복원 시험: 서버에서 `sudo voicedeal-restore-test`는 가장 최근 서버 덤프를, `sudo voicedeal-restore-test --drive`는 Drive의 가장 최근 암호화 사본을 내려받아 비밀문구로 푼 것을 임시 DB(`voicedeal_restore_test`)에 넣고 회원·거래 수를 센 뒤 지웁니다(운영 DB는 건드리지 않음). 백업은 원본 덤프의 SHA-256(`voicedeal-<시각>.dump.sha256`)도 함께 Drive에 올리고, `--drive` 시험은 풀어 낸 덤프와 해시가 다르면 실패로 끝납니다(암호화 방식이 변조를 스스로 알아채지 못해서. 해시가 없는 예전 백업은 건너뜀). 매달 1일 04:00(KST)에 `--drive`로 자동 실행되어 백업 로그에 "복원 시험 성공" 줄이 남습니다.

#### 서버 상태(관리자 대시보드)

- 관리자 대시보드의 백업 칸 아래에 서버 상태가 나옵니다(`GET /api/admin/dashboard`의 `server`): 디스크 여유(서버 루트 `/`, `df`의 avail), 메모리 여유(`/proc/meminfo`의 MemAvailable, `free`의 available과 같은 값), 앱 힙(마지막 GC 직후 사용량 / `-Xmx`), 최근 24시간 ERROR 로그 수.
- 기준: 디스크 여유 15% 미만, 메모리 여유 10% 미만, GC 직후 힙 90% 초과, 오류 로그 5건 이상이면 그 항목이 빨갛게 바뀌고 칸 제목에 "서버 확인 필요"가 뜹니다. 속성 `app.server-status.disk-free-percent`·`memory-free-percent`·`heap-used-percent`·`errors-24h`(디스크 경로는 `disk-path`)로 바꿉니다. 화면 경고를 시험하려면 로컬에서 `--app.server-status.disk-free-percent=100`으로 띄우면 됩니다.
- 오류 수는 앱이 자기 로그를 직접 셉니다(앱 계정은 journald를 읽을 수 없음). 앱을 다시 시작하면 0부터 다시 세며, 시작한 지 24시간이 안 되면 화면에 "오류 로그(앱 시작 후)"로 나옵니다. 내용은 서버에서 `sudo journalctl -u voicedeal -p err --since "24 hours ago"`로 봅니다.

#### DB 크기와 기록 정리(관리자 대시보드)

- 서버 상태 칸 아래에 DB 칸이 나옵니다(`GET /api/admin/dashboard`의 `database`, `AdminDatabaseStatus`): 제목에 전체 DB 크기(`pg_database_size`), 아래에 큰 표 6개의 크기(인덱스·TOAST 포함 `pg_total_relation_size`)와 줄 수(통계 대략값 `n_live_tup`이라 전체를 세지 않음, 갓 만든 표는 0으로 보일 수 있음).
- 그 아래 기록 정리 줄은 정리 작업(하루 지난 채팅, 처리 30일 지난 신고 사진, 7일 지난 요청 응답, 베팅 없이 하루 지난 공유 판)이 마지막으로 돈 시각과 그때 지운 개수입니다. 0개여도 돌았으면 시각이 바뀝니다. 앱 메모리(`CleanupHistory`)에만 두므로 앱을 다시 켜면 비고, 켜고 1~2분 뒤 첫 정리부터 다시 찹니다. 정리는 한 시간마다 도니 두 시간 넘게 시각이 그대로면 칸이 빨갛게 바뀝니다.
