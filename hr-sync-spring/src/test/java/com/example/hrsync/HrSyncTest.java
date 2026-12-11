package com.example.hrsync;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** Both sources against real JDBC (H2 in Oracle mode) and a real local HTTP server. */
class HrSyncTest {
    private DriverManagerDataSource target;
    private DriverManagerDataSource hrDb;
    private JdbcTemplate t;
    private JdbcTemplate h;
    private HttpServer http;
    private final AtomicReference<String> restBody = new AtomicReference<>();
    private final AtomicReference<Integer> restStatus = new AtomicReference<>(200);

    @BeforeEach
    void setUp() throws Exception {
        String id = Long.toString(System.nanoTime());
        target = new DriverManagerDataSource("jdbc:h2:mem:target" + id + ";MODE=Oracle;DB_CLOSE_DELAY=-1", "sa", "");
        hrDb = new DriverManagerDataSource("jdbc:h2:mem:hr" + id + ";MODE=Oracle;DB_CLOSE_DELAY=-1", "sa", "");
        t = new JdbcTemplate(target);
        h = new JdbcTemplate(hrDb);
        t.execute("CREATE TABLE hr_employee (employee_id VARCHAR(50) PRIMARY KEY, name VARCHAR(100), email VARCHAR(200),"
            + " department VARCHAR(200), title VARCHAR(100), manager_id VARCHAR(50), status VARCHAR(50),"
            + " active NUMBER(1) DEFAULT 1 NOT NULL, synced_at TIMESTAMP NOT NULL)");
        // HR side: table + view with Oracle-style upper-case columns
        h.execute("CREATE TABLE hr_master (emp_no VARCHAR(20), emp_nm VARCHAR(50), email VARCHAR(100), dept_nm VARCHAR(50),"
            + " pos_nm VARCHAR(50), mgr_no VARCHAR(20), stat_cd VARCHAR(5))");
        h.execute("CREATE SCHEMA HRADM");
        h.execute("CREATE VIEW HRADM.HR_EMP_V AS SELECT emp_no AS EMP_NO, emp_nm AS EMP_NM, email AS MAIL, dept_nm AS DEPT_NM,"
            + " pos_nm AS POS_NM, mgr_no AS MGR_NO, stat_cd AS STAT_CD FROM hr_master");

        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/api/users", ex -> {
            if (!"Bearer dev-token".equals(ex.getRequestHeaders().getFirst("Authorization"))) {
                ex.sendResponseHeaders(401, -1); ex.close(); return;
            }
            byte[] b = restBody.get().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(restStatus.get(), b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        // stand-in for a "/mc2/rest" NAC: API key in the query, numbered pages, list under "result"
        http.createContext("/mc2/rest/users", ex -> {
            java.util.Map<String, String> q = new HashMap<>();
            String raw = ex.getRequestURI().getRawQuery();
            for (String kv : raw == null ? new String[0] : raw.split("&")) {
                String[] p = kv.split("=", 2);
                q.put(p[0], p.length > 1 ? java.net.URLDecoder.decode(p[1], "UTF-8") : "");
            }
            seenQueries.add(raw);
            if (!"{key-123}".equals(q.get("apiKey"))) {
                ex.sendResponseHeaders(401, -1); ex.close(); return;
            }
            int page = Integer.parseInt(q.getOrDefault("page", "1"));
            int size = Integer.parseInt(q.getOrDefault("pageSize", "30"));
            StringBuilder items = new StringBuilder();
            for (int i = (page - 1) * size; i < Math.min(mc2Total.get(), page * size); i++) {
                if (items.length() > 0) items.append(',');
                items.append("{\"user_id\":\"E").append(2000 + i).append("\",\"user_name\":\"u").append(i)
                    .append("\",\"user_dept\":\"D\",\"user_position\":\"P\",\"user_email\":\"u").append(i)
                    .append("@corp.example\",\"user_status\":").append(i == 2 ? 0 : 1).append("}");
            }
            byte[] b = ("{\"total\":" + mc2Total.get() + ",\"result\":[" + items + "]}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        http.start();
    }

    private final java.util.List<String> seenQueries = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final java.util.concurrent.atomic.AtomicInteger mc2Total = new java.util.concurrent.atomic.AtomicInteger(5);

    private HrSyncProperties.Rest mc2(String key, int pageSize) {
        HrSyncProperties.Rest r = new HrSyncProperties.Rest();
        r.setUrl("http://127.0.0.1:" + http.getAddress().getPort() + "/mc2/rest/users?view=user");
        r.setRoot("result");
        r.setPaging("page");
        r.setPageSize(pageSize);
        r.setApiKey(key);
        return r;
    }

    private static Map<String, String> mc2Map() {
        Map<String, String> m = new HashMap<>();
        m.put("employeeId", "user_id"); m.put("name", "user_name"); m.put("email", "user_email");
        m.put("department", "user_dept"); m.put("title", "user_position"); m.put("status", "user_status");
        return m;
    }

    @Test
    void mc2Nac_apiKeyNumberedPages_statusDecidesActive() throws Exception {
        service(new RestHrSource(mc2("{key-123}", 2)), mc2Map(), "1").syncOnce();
        assertEquals(5L, ((Number) col("SELECT COUNT(*) FROM hr_employee")).longValue());
        assertEquals(0, ((Number) col("SELECT active FROM hr_employee WHERE employee_id='E2002'")).intValue());   // status 0
        assertEquals(1, ((Number) col("SELECT active FROM hr_employee WHERE employee_id='E2004'")).intValue());
        // pages 1,2,3 (2+2+1), the last one short -> stop; key and other params kept on every page
        assertEquals(3, seenQueries.size());
        assertTrue(seenQueries.get(2).contains("page=3") && seenQueries.get(2).contains("pageSize=2")
            && seenQueries.get(2).contains("view=user") && seenQueries.get(2).contains("apiKey=%7Bkey-123%7D"), seenQueries.get(2));
        // exact multiple of the page size: one extra, empty page ends it
        seenQueries.clear();
        mc2Total.set(4);
        service(new RestHrSource(mc2("{key-123}", 2)), mc2Map(), "1").syncOnce();
        assertEquals(3, seenQueries.size());
    }

    @Test
    void mc2Nac_wrongKey_failsWithoutLeakingTheKey() {
        RestHrSource src = new RestHrSource(mc2("secret-WRONG", 2));
        Exception e = assertThrows(Exception.class, () -> service(src, mc2Map(), "1").syncOnce());
        String all = e.toString() + (e.getCause() == null ? "" : e.getCause().toString());
        assertFalse(all.contains("secret-WRONG"), all);
        assertTrue(all.contains("401"), all);
        assertFalse(src.describe().contains("secret-WRONG"));
        // unreachable host: the I/O error message carries the URL -> masked too
        HrSyncProperties.Rest down = mc2("secret-WRONG", 2);
        down.setUrl("http://127.0.0.1:1/mc2/rest/users");
        down.setTimeoutMs(1000);
        Exception e2 = assertThrows(Exception.class, () -> new RestHrSource(down).readAll());
        assertFalse(e2.getMessage().contains("secret-WRONG"), e2.getMessage());
    }

    @Test
    void mc2Nac_pageParamIgnored_stopsAtMaxPages() {
        // a server that ignores "page" would return the same full page forever
        mc2Total.set(1000);
        HrSyncProperties.Rest r = mc2("{key-123}", 10);
        r.setMaxPages(3);
        r.setPageSize(1);
        assertThrows(IllegalStateException.class, () -> new RestHrSource(r).readAll());
        HrSyncProperties.Rest bad = mc2("{key-123}", 10);
        bad.setPaging("offset");
        assertThrows(IllegalStateException.class, () -> new RestHrSource(bad));
    }

    @AfterEach
    void tearDown() {
        http.stop(0);
        // unique in-memory DB names per test, so nothing leaks between tests
        try { t.execute("DROP ALL OBJECTS"); h.execute("DROP ALL OBJECTS"); } catch (Exception ignored) { }
    }

    private HrSyncService service(HrSource src, Map<String, String> map, String... active) {
        return new HrSyncService(src, new HrMapper(map, Arrays.asList(active)), new HrEmployeeRepository(target),
            new TransactionTemplate(new DataSourceTransactionManager(target)), 0.5);
    }

    private Object col(String sql, Object... args) {
        return t.queryForObject(sql, Object.class, args);
    }

    private HrSyncProperties.Rest rest(String token) {
        HrSyncProperties.Rest r = new HrSyncProperties.Rest();
        r.setUrl("http://127.0.0.1:" + http.getAddress().getPort() + "/api/users");
        r.setRoot("items");
        r.setToken(token);
        return r;
    }

    private static String emp(String id, String name, String dept, String mgr) {
        return "{\"employeeId\":\"" + id + "\",\"name\":\"" + name + "\",\"email\":\"" + id.toLowerCase() + "@corp.example\","
            + "\"department\":\"" + dept + "\",\"title\":\"사원\"" + (mgr == null ? "" : ",\"manager\":\"" + mgr + "\"") + "}";
    }

    @Test
    void restInsertUpdateDeactivateAndRerun() throws Exception {
        HrSyncService s = service(new RestHrSource(rest("dev-token")), Collections.emptyMap());
        restBody.set("{\"items\":[" + emp("E1001", "홍길동", "개발팀", null) + "," + emp("E1002", "김영희", "인사팀", "E1001")
            + "," + emp("E1003", "이철수", "영업팀", "E1001") + "]}");
        Map<String, Integer> r = s.syncOnce();
        assertEquals(Arrays.asList(3, 0, 0), Arrays.asList(r.get("inserted"), r.get("updated"), r.get("deactivated")));
        r = s.syncOnce();
        assertEquals(Arrays.asList(0, 0, 0), Arrays.asList(r.get("inserted"), r.get("updated"), r.get("deactivated")));

        restBody.set("{\"items\":[" + emp("E1001", "홍길동", "기획팀", null) + "," + emp("E1002", "김영희", "인사팀", "E1001") + "]}");
        r = s.syncOnce();
        assertEquals(Arrays.asList(0, 1, 1), Arrays.asList(r.get("inserted"), r.get("updated"), r.get("deactivated")));
        assertEquals("기획팀", col("SELECT department FROM hr_employee WHERE employee_id = ?", "E1001"));
        assertEquals(0, ((Number) col("SELECT active FROM hr_employee WHERE employee_id = ?", "E1003")).intValue());
    }

    @Test
    void restFailuresNeverChangeTheTable() throws Exception {
        restBody.set("{\"items\":[" + emp("E1001", "홍길동", "개발팀", null) + "," + emp("E1002", "김영희", "인사팀", null)
            + "," + emp("E1003", "이철수", "영업팀", null) + "]}");
        service(new RestHrSource(rest("dev-token")), Collections.emptyMap()).syncOnce();

        HrSyncService s = service(new RestHrSource(rest("dev-token")), Collections.emptyMap());
        restBody.set("{\"items\":[]}");
        assertThrows(IllegalStateException.class, s::syncOnce);                       // empty list
        restBody.set("{\"items\":[" + emp("E1001", "홍길동", "개발팀", null) + "]}");
        assertTrue(assertThrows(IllegalStateException.class, s::syncOnce).getMessage().contains("Nothing was changed")); // 1 of 3
        restBody.set("{\"error\":\"maintenance\"}");
        assertThrows(IllegalStateException.class, s::syncOnce);                       // no list
        restStatus.set(500);
        assertThrows(Exception.class, s::syncOnce);                                    // server error
        restStatus.set(200);
        assertThrows(Exception.class, service(new RestHrSource(rest("wrong")), Collections.emptyMap())::syncOnce); // 401

        assertEquals(3, ((Number) col("SELECT COUNT(*) FROM hr_employee WHERE active = 1")).intValue());
    }

    @Test
    void viewSourceWithOracleStyleColumnsAndStatusCodes() throws Exception {
        h.update("INSERT INTO hr_master VALUES ('E1001','홍길동','hong@corp.example','개발팀','과장',NULL,'W')");
        h.update("INSERT INTO hr_master VALUES ('E1002','김영희','kim@corp.example','인사팀','대리','E1001','W')");
        h.update("INSERT INTO hr_master VALUES ('E1003','이철수','lee@corp.example','영업팀','사원','E1001','R')");
        h.update("INSERT INTO hr_master VALUES (NULL,'사번없음','x@corp.example','?','?',NULL,'W')");
        h.update("INSERT INTO hr_master VALUES ('E1001','중복','dup@corp.example','?','?',NULL,'W')");

        Map<String, String> map = new HashMap<>();
        map.put("employeeId", "emp_no");   // lower case on purpose: view columns are matched case-insensitively
        map.put("name", "EMP_NM");
        map.put("email", "MAIL");
        map.put("department", "DEPT_NM");
        map.put("title", "POS_NM");
        map.put("manager", "MGR_NO");
        map.put("status", "STAT_CD");
        HrSyncService s = service(new ViewHrSource(hrDb, "HRADM.HR_EMP_V", 30), map, "W");

        Map<String, Integer> r = s.syncOnce();
        assertEquals(3, r.get("inserted").intValue());
        assertEquals(2, r.get("skipped").intValue());
        assertEquals("홍길동", col("SELECT name FROM hr_employee WHERE employee_id = ?", "E1001"));
        assertEquals("E1001", col("SELECT manager_id FROM hr_employee WHERE employee_id = ?", "E1002"));
        assertEquals(0, ((Number) col("SELECT active FROM hr_employee WHERE employee_id = ?", "E1003")).intValue()); // retired

        h.update("DELETE FROM hr_master WHERE emp_no = 'E1002'");
        assertEquals(1, s.syncOnce().get("deactivated").intValue());

        h.update("DELETE FROM hr_master");                                             // view suddenly empty
        assertThrows(IllegalStateException.class, s::syncOnce);
        assertEquals(1, ((Number) col("SELECT COUNT(*) FROM hr_employee WHERE active = 1")).intValue());
    }

    @Test
    void unsafeViewNameIsRefused() {
        assertThrows(IllegalStateException.class, () -> new ViewHrSource(hrDb, "HR_EMP_V; DROP TABLE x", 30));
        assertThrows(IllegalStateException.class, () -> new ViewHrSource(hrDb, "", 30));
        new ViewHrSource(hrDb, "HRADM.HR_EMP_V", 30);
    }

    @Test
    void failureInTheMiddleRollsBackEverything() throws Exception {
        restBody.set("{\"items\":[" + emp("E1001", "홍길동", "개발팀", null) + "]}");
        service(new RestHrSource(rest("dev-token")), Collections.emptyMap()).syncOnce();
        // second employee has a name longer than the column -> the insert fails after E1001 was updated
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 150; i++) longName.append('x');
        restBody.set("{\"items\":[" + emp("E1001", "홍길동", "변경팀", null) + "," + emp("E1009", longName.toString(), "개발팀", null) + "]}");
        assertThrows(Exception.class, service(new RestHrSource(rest("dev-token")), Collections.emptyMap())::syncOnce);
        assertEquals("개발팀", col("SELECT department FROM hr_employee WHERE employee_id = ?", "E1001"));
        assertEquals(1, ((Number) col("SELECT COUNT(*) FROM hr_employee")).intValue());
    }
}
