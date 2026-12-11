# 인사정보 동기화 배치 (Java / Spring Boot)

인사정보를 **REST API** 또는 **DB View** 에서 읽어 업무 시스템이 조회하는 테이블 `hr_employee` 로 동기화하는 배치입니다.
Spring Boot 2.5.3 / **Java 8 (8u202)** 이상 (현장 버전에 맞춤, 2.7 에서도 동작), JDBC 라서 Oracle · MSSQL · MySQL/MariaDB · PostgreSQL 어느 DB 든 **드라이버만 추가**하면 됩니다.
(같은 기능의 Node 버전은 `server/hr-sync/`, 설명은 [docs/hr-sync.md](../docs/hr-sync.md))

## 규칙 (두 방식 공통)
- 새 직원 → INSERT, 바뀐 직원 → UPDATE, 원천에서 사라진 직원 → `active = 0` (행은 남김)
- **안전장치**: 원천이 비었거나 기존 재직자의 50% 미만이면(장애, 권한 오류 등) **아무것도 바꾸지 않고 실패**
- 사번 없는 행, 중복 사번은 건너뜀
- 한 번의 실행 = 하나의 트랜잭션 (중간 오류 시 전부 롤백)
- 성공 시 종료 코드 0, 실패 시 1 + 로그 `[hr-sync] FAILED: ...`

## 1. 준비
1. 대상 테이블 생성: `sql/hr_employee.sql` (DB 에 맞는 블록, DBA 가 1회)
2. `pom.xml` 에서 사용하는 DB 의 JDBC 드라이버 주석 해제 (예: Oracle → `ojdbc8`)
3. 빌드: `mvn package` → `target/hr-sync-spring-1.0.0.jar`
   (이클립스: Import → Existing Maven Projects → 이 폴더, Run As → Maven build → `package`)

## 2. 설정 (jar 옆에 `application.yml` 을 두면 그 값이 우선)

### 방식 A: REST API
```yaml
spring:
  datasource:                       # 대상 DB (hr_employee)
    url: jdbc:oracle:thin:@//db.corp.example:1521/APPDB
    username: hr_sync
    password: "********"
hr-sync:
  source: rest
  active-values: [ACTIVE]           # 재직을 뜻하는 상태 값 (비우면 목록 전원 재직)
  field-map: { employeeId: empNo, name: nm, email: email, department: dept.name, title: pos, manager: mgrNo, status: stat }
  rest:
    url: https://hr.corp.example/api/employees
    root: items                     # 응답에서 목록 위치 (응답이 바로 배열이면 "")
    next: ""                        # 페이지 나뉘면 다음 페이지 URL 위치 (예: paging.next)
    token: "********"               # 또는 username / password (Basic)
```

### 방식 A-2: NAC REST API (`/mc2/rest` 형식)
NAC 제품 중 REST API 가 `https://NAC:8443/mc2/rest/...` 에 있고, API Key 를 주소 끝 `?apiKey=` 로 받으며, 사용자 정보가
`user_id`, `user_name`, `user_dept`, `user_position`, `user_email`, `user_status` 로 오는 형식입니다. 프로필 `nac-mc2` 에 미리 맞춰 두었습니다.
```bash
HR_SYNC_REST_URL=https://nac.corp.example:8443/mc2/rest/users HR_SYNC_REST_API_KEY=발급받은키 \
java -jar hr-sync-spring-1.0.0.jar --spring.profiles.active=nac-mc2
```
- 페이지: `?page=1&pageSize=100`, `page=2` … 받은 건수가 100 보다 적으면 끝 (`paging: page`). 끝나지 않으면 `max-pages`(200)에서 실패.
- API Key 는 환경변수로만 주세요. 로그·오류 메시지에 찍히지 않습니다 (주소에 직접 `?apiKey=` 를 쓰면 로그에 남으니 쓰지 마세요).
- **실제 장비에서 먼저 1번 호출해 보고 맞출 것** (공개 명세에 없는 부분 — 가짜 서버는 아래처럼 가정):

| 확인할 것 | 설정 | 가짜 서버의 가정 |
|---|---|---|
| 목록이 응답의 어디에 있는지 | `HR_SYNC_REST_ROOT` | `{"total":5,"result":[...]}` → `result` |
| 사번이 어느 필드인지 | `HR_NAC_EMPLOYEE_ID_FIELD` | `user_id` |
| 재직을 뜻하는 `user_status` 값 | `HR_SYNC_ACTIVE_VALUES` | `1` (0 = 퇴사) |
| 상급자(관리자) 필드 | `HR_NAC_MANAGER_FIELD` | `user_custom01` (표준 필드 없음) |
- API Key 는 **조회만 가능한 관리자 계정**으로 발급받으세요 (키가 계정 권한을 그대로 가짐).
- NAC 인증서가 사설 인증서면 JRE 의 cacerts 에 등록하세요 (`keytool -importcert -alias nac -file nac.crt -keystore "%JAVA_HOME%\jre\lib\security\cacerts"`). 인증서 검사를 끄지 마세요.

### 방식 B: DB View
```yaml
spring:
  datasource:                       # 대상 DB (hr_employee)
    url: jdbc:oracle:thin:@//db.corp.example:1521/APPDB
    username: hr_sync
    password: "********"
hr-sync:
  source: view
  active-values: [W]
  field-map: { employeeId: EMP_NO, name: EMP_NM, email: MAIL, department: DEPT_NM, title: POS_NM, manager: MGR_NO, status: STAT_CD }
  view:
    name: HRADM.HR_EMP_V            # 스키마.뷰 (영문/숫자/_ 만 허용)
    url: jdbc:oracle:thin:@//hrdb.corp.example:1521/HRDB   # 인사 DB
    username: sso_reader            # 읽기 전용 계정 (View 에 SELECT 만)
    password: "********"
```
- View 컬럼 이름은 대소문자를 구분하지 않고 맞춥니다 (Oracle 의 대문자 컬럼 그대로 써도 됨).
- 인사 쪽에 요청할 것: View 이름, 컬럼 목록, 재직 상태 코드, 읽기 전용 계정, 방화벽(DB 포트) — 예시는 `sql/hr_emp_view_example.sql`.

비밀번호·토큰은 파일 대신 환경변수로도 줄 수 있습니다: `HR_TARGET_DB_PASSWORD`, `HR_SYNC_REST_TOKEN`, `HR_SYNC_VIEW_DB_PASSWORD` (전체 목록은 `src/main/resources/application.yml`).

## 3. 실행
```
java -jar hr-sync-spring-1.0.0.jar                          # 1회 실행 후 종료 (기본)
java -jar hr-sync-spring-1.0.0.jar --hr-sync.run-once=false  # 계속 떠 있으면서 cron(기본 매시 7분)마다 실행
```
Windows 작업 스케줄러 (매시간, 1회 실행 방식):
```
schtasks /Create /SC HOURLY /TN "HrSyncJava" /TR "cmd /c cd /d C:\sso\hr-sync && java -jar hr-sync-spring-1.0.0.jar >> C:\sso\logs\hr-sync.log 2>&1"
```

## 4. 로컬에서 바로 해 보기 (DB 설치 없이 H2)
```bash
mvn package
# REST: 가짜 인사 API (cd ../server && npm run dev-nac) 를 띄운 뒤
HR_TARGET_DB_URL="jdbc:h2:file:./hrdemo;MODE=Oracle;INIT=RUNSCRIPT FROM 'sql/demo-h2-target.sql'" \
HR_SYNC_REST_URL=http://127.0.0.1:9060/api/users HR_SYNC_REST_TOKEN=dev-token \
java -jar target/hr-sync-spring-1.0.0.jar

# NAC REST (/mc2/rest 형식): 같은 가짜 서버, API Key 방식 + 번호 페이지 (E1003 은 user_status 0 → 퇴사 처리)
HR_TARGET_DB_URL="jdbc:h2:file:./hrdemo;MODE=Oracle;INIT=RUNSCRIPT FROM 'sql/demo-h2-target.sql'" \
HR_SYNC_REST_API_KEY=dev-api-key HR_SYNC_REST_PAGE_SIZE=2 \
java -jar target/hr-sync-spring-1.0.0.jar --spring.profiles.active=nac-mc2

# VIEW: 가짜 인사 DB(H2, View HRADM.HR_EMP_V)
HR_TARGET_DB_URL="jdbc:h2:file:./hrdemo;MODE=Oracle;INIT=RUNSCRIPT FROM 'sql/demo-h2-target.sql'" \
HR_SYNC_SOURCE=view HR_SYNC_VIEW=HRADM.HR_EMP_V HR_SYNC_VIEW_DB_USER=sa \
HR_SYNC_VIEW_DB_URL="jdbc:h2:mem:hr;MODE=Oracle;INIT=RUNSCRIPT FROM 'sql/demo-h2-hr-view.sql'" \
java -jar target/hr-sync-spring-1.0.0.jar --hr-sync.active-values=W \
  --hr-sync.field-map.employeeId=EMP_NO --hr-sync.field-map.name=EMP_NM --hr-sync.field-map.email=MAIL \
  --hr-sync.field-map.department=DEPT_NM --hr-sync.field-map.title=POS_NM --hr-sync.field-map.manager=MGR_NO \
  --hr-sync.field-map.status=STAT_CD
```
(Windows cmd 에서는 `set 이름=값` 으로 한 줄씩 설정한 뒤 `java -jar ...`)

테스트: `mvn test` — H2(Oracle 모드) + 실제 로컬 HTTP 서버로 REST/View 각각의 추가·변경·퇴사 처리, 빈 응답·권한 오류·500·형식 오류 시 무변경, 위험한 View 이름 거부, 중간 오류 롤백을 확인합니다.

## 확인된 것 / 아닌 것
- 확인: Spring Boot 2.5.3 에서 `mvn test` 8개 통과, jar 로 REST(가짜 인사 API)·NAC REST(`/mc2/rest` 형식 가짜 서버, 3페이지)·View(H2) 실제 실행, 잘못된 토큰/키 시 종료 코드 1 (키는 로그에 안 남음)
- 미확인: 실제 Oracle/MSSQL 등 운영 DB 와 실제 인사 API/View, **실제 NAC 장비** (목록 응답 형식·상태 값·사번 필드, 드라이버·방화벽·계정은 현장에서 확인)
