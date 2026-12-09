# 인사정보 동기화 (REST 또는 DB View → DB) 와 SSO 의 역할

## 구조

```
인사 시스템(NAC 등) ──REST(목록)──> [동기화 스케줄러] ──> DB (hr_employee) <── 각 업무 시스템이 조회
                                                                   ▲
Keycloak ──로그인/토큰(누구인지: 사번·이메일·그룹)──> SSO 서버 ──> 업무 시스템 (사번으로 DB 조회)
```

- **SSO 서버는 로그인 때 인사 시스템을 호출하지 않습니다.** "누구인지"(사번, 이메일, 그룹)만 알려 줍니다. (`NAC_API_URL` 은 비워 둠)
- **부서·직급·관리자 같은 인사정보는 DB** 에서 읽습니다. 스케줄러가 인사 REST API 의 전체 목록을 주기적으로 읽어 DB 에 반영합니다.
- 업무 시스템은 SSO 로 받은 **사번(`employeeId`)** 으로 DB 를 조회합니다.

## 동기화 규칙 (`server/hr-sync/`)

| 상황 | 처리 |
|---|---|
| 새 직원 | 추가 (`inserted`) |
| 값이 바뀜(부서 이동 등) | 갱신 (`updated`) |
| 목록에서 사라짐(퇴사) | 행은 **지우지 않고** `active = 0` (`deactivated`) |
| 사번이 없는 항목 / 같은 사번 중복 | 건너뜀(`skipped`) |
| API 가 빈 목록·오류 응답, 또는 알려진 직원의 50% 미만만 돌려줌 | **아무것도 바꾸지 않고 실패** (전원 퇴사 처리 사고 방지, `HR_SYNC_MIN_RATIO`) |
| 인증 실패, 응답 형식 이상 | 실패, DB 변경 없음 |
| 반영 중 오류 | 전체 롤백 |

한 번의 실행은 하나의 트랜잭션입니다. 결과 요약이 로그에 `[hr-sync] {"fetched":..,"inserted":..}` 로 남습니다.

## 테이블 (`hr_employee`)

| 컬럼 | 설명 |
|---|---|
| `employee_id` (PK) | 사번. SSO 토큰의 `employeeNumber` 와 같은 값이어야 함 |
| `name`, `email`, `department`, `title` | |
| `manager_id` | 관리자 사번 |
| `status` | 인사 시스템의 상태 값 그대로 |
| `active` | 재직 여부 (1/0) |
| `synced_at` | 마지막 동기화 시각 |

## 실행

`server\.env` 에 추가:

```
HR_SYNC_URL=https://hr.corp.example/api/employees        # 전체 목록을 주는 주소
HR_SYNC_ROOT=items                                       # 응답에서 목록의 위치 (응답이 바로 배열이면 비움)
HR_SYNC_NEXT=                                            # 목록이 페이지로 나뉘면 다음 페이지 주소의 위치
HR_SYNC_API_TOKEN=...                                    # 또는 HR_SYNC_API_USER / HR_SYNC_API_PASSWORD
HR_SYNC_FIELD_MAP={"employeeId":"empNo","name":"nm","department":"dept","title":"pos","manager":"mgrNo","status":"stat"}
HR_SYNC_ACTIVE_VALUES=ACTIVE                             # 재직을 뜻하는 status 값 (비우면 목록에 있으면 재직)
HR_SYNC_DB=sqlite
HR_SYNC_SQLITE_FILE=C:\sso\hr.db
```

```
cd server
node hr-sync\run.js                 한 번 실행 (종료 코드 0 성공 / 1 실패)
node hr-sync\run.js --every 60      지금 한 번, 이후 60분마다 (계속 실행)
```

**Windows 작업 스케줄러 예 (매시간):**
```
schtasks /Create /SC HOURLY /TN "HrSync" /TR "cmd /c cd /d C:\sso\app\server && node hr-sync\run.js >> C:\sso\logs\hr-sync.log 2>&1"
```
실패(종료 코드 1)는 로그의 `[hr-sync] FAILED:` 줄로 확인하고, 작업 스케줄러/모니터링에서 알림을 거세요.

연습: `npm run dev-nac` 로 가짜 인사 API 를 띄우고 `HR_SYNC_URL=http://127.0.0.1:9060/api/users`, `HR_SYNC_ROOT=items`, `HR_SYNC_API_TOKEN=dev-token`, `HR_SYNC_FIELD_MAP={"manager":"manager"}` 로 실행해 보세요.

## Java/Spring 배치 버전 (`hr-sync-spring/`)

같은 규칙의 동기화를 **Java/Spring Boot 배치**로도 만들었습니다. REST 방식과 DB View 방식을 설정 하나(`hr-sync.source: rest | view`)로 고르고, JDBC 를 쓰므로 Oracle · MSSQL · MySQL · PostgreSQL 등 **드라이버만 추가하면 어느 DB 든** 동작합니다. 업무 시스템이 Java 라면 이 버전을 권장합니다. 사용법: [hr-sync-spring/README.md](../hr-sync-spring/README.md)

## 인사정보를 DB View 로 받는 경우

NAC/인사 쪽이 REST 대신 **DB View** 를 열어 주는 경우도 같은 스케줄러로 처리합니다. 읽는 곳만 바뀌고, 필드 매핑·재직 상태·퇴사자 `active=0`·안전장치(빈 결과나 50% 미만이면 아무것도 바꾸지 않음)·트랜잭션 규칙은 REST 와 똑같습니다.

```
HR_SYNC_SOURCE=view
HR_SYNC_VIEW=HRADM.HR_EMP_V          # 스키마.뷰 이름 (영문/숫자/_ 만 허용)
HR_SYNC_FIELD_MAP={"employeeId":"EMP_NO","name":"EMP_NM","email":"MAIL","department":"DEPT_NM","title":"POS_NM","manager":"MGR_NO","status":"STAT_CD"}
HR_SYNC_ACTIVE_VALUES=W              # 재직을 뜻하는 상태 코드
```

- **읽기 전용 계정**으로 View 에 `SELECT` 권한만 받으세요. 우리 쪽은 View 전체를 한 번에 `SELECT * FROM <View>` 합니다.
- Oracle 은 컬럼 이름을 **대문자**로 돌려주므로 `HR_SYNC_FIELD_MAP` 도 대문자로 씁니다.
- View 를 읽는 리더는 지금 **시연용 SQLite**(`hr-sync/sqlite-view-reader.js`)만 있습니다. 실제 DB(Oracle 등)는 같은 약속(`readAll(뷰이름)` → 행 목록)으로 그 DB 드라이버를 써서 작성해야 하므로, **View 가 있는 DB 종류**를 알려 주세요.

**REST 와 View 중 고를 수 있다면**

| | REST API | DB View |
|---|---|---|
| 연결 | HTTPS 한 개 (방화벽 단순) | DB 포트 개방 + DB 계정/드라이버 필요 |
| 변경 영향 | API 형식이 계약이라 비교적 안정 | 원천 테이블/컬럼 변경에 직접 영향 |
| 보안 | 토큰, 필요한 필드만 노출 | DB 계정 관리, View 로 컬럼 제한 필요 |
| 대량 처리 | 페이지 나눔 필요 | 한 번에 읽기 쉬움 |

선택권이 있다면 **REST 를 권장**합니다. View 만 가능하면 위 설정으로 같은 결과를 얻습니다.
업무 시스템이 View 를 **직접** 조회하게(동기화 없이) 하는 것도 가능하지만, 인사 DB 가 멈추면 업무 시스템도 함께 멈추고 DB 계정이 시스템마다 늘어나므로 권하지 않습니다.

## 운영 DB 어댑터 (필요)

`hr-sync/sqlite-adapter.js` 는 **시연용(SQLite)** 입니다. 실제 DB(Oracle, MySQL, PostgreSQL, MSSQL 등)용 어댑터는 같은 4가지 동작(알려진 재직자 수 조회, upsert, 목록에 없는 사람 `active=0`, 트랜잭션)을 그 DB 의 드라이버로 작성해야 합니다. DB 종류를 알려 주시면 만들 수 있습니다. 예: Oracle 의 upsert 는 `MERGE INTO hr_employee ... USING dual ...`, MySQL 은 `INSERT ... ON DUPLICATE KEY UPDATE`.
(SQLite 어댑터는 Node 의 내장 `node:sqlite` 를 쓰므로 Node 22.5 이상이 필요하고 실험 기능 경고가 출력됩니다.)

## 업무 시스템에서 조회 (JSP 예제)

`clients/jsp/examples/hr-lookup/` 의 `HrRepository.java`, `hr-profile.jsp`:
- JNDI DataSource `jdbc/hr` 로 `hr_employee` 를 사번으로 조회
- 조회 결과를 세션에 담아 두고 N분마다 다시 읽음(동기화 반영)
- 동기화 전 신규 입사자는 "없음" 으로 정상 처리, `active=false` 면 재직자가 아님을 표시
- 화면에 찍는 값은 HTML 이스케이프

## 꼭 정해야 할 것

1. **조인 키**: 사번을 권장(이메일은 바뀔 수 있음). Keycloak 토큰의 `employeeNumber` 와 DB 의 `employee_id` 가 같은 값인지 확인.
2. **퇴사자 차단**: DB 의 `active=0` 은 앱에서 쓰는 정보일 뿐, **Keycloak 계정 비활성화와 별개**입니다. 퇴사 후 Keycloak 계정이 언제 비활성화되는지 담당 쪽에 확인하고, 필요하면 앱에서 `active=false` 사용자의 접근을 막으세요.
3. **권한(그룹)의 기준**: 관리자 같은 권한을 Keycloak 그룹(토큰)으로 볼지 DB 로 볼지 한 곳으로 정하세요. 현재 `ACCESS_RULES` / JSP `accessRules` 는 토큰의 `groups` 를 씁니다.
4. **동기화 주기와 지연**: 부서 이동·퇴사는 다음 동기화 전까지 DB 에 반영되지 않습니다. 필요한 최신성(예: 1시간)에 맞춰 주기를 정하세요.
