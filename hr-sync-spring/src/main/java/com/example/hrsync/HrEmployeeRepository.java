package com.example.hrsync;

import java.sql.Timestamp;
import java.util.HashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Target table hr_employee (sql/hr_employee.sql). Plain SELECT / INSERT / UPDATE only, so the same code runs on
 * Oracle, MSSQL, MySQL/MariaDB, PostgreSQL, H2 without dialect-specific MERGE / UPSERT.
 */
public class HrEmployeeRepository {
    private final JdbcTemplate jdbc;

    public HrEmployeeRepository(DataSource db) {
        this.jdbc = new JdbcTemplate(db);
    }

    public int knownActiveCount() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM hr_employee WHERE active = 1", Integer.class);
        return n == null ? 0 : n;
    }

    public Map<String, HrRecord> loadAll() {
        Map<String, HrRecord> out = new HashMap<>();
        jdbc.query("SELECT employee_id, name, email, department, title, manager_id, status, active FROM hr_employee", rs -> {
            HrRecord r = new HrRecord();
            r.employeeId = rs.getString("employee_id");
            r.name = rs.getString("name");
            r.email = rs.getString("email");
            r.department = rs.getString("department");
            r.title = rs.getString("title");
            r.manager = rs.getString("manager_id");
            r.status = rs.getString("status");
            r.active = rs.getInt("active") == 1;
            out.put(r.employeeId, r);
        });
        return out;
    }

    public void insert(HrRecord r, Timestamp now) {
        jdbc.update("INSERT INTO hr_employee (employee_id, name, email, department, title, manager_id, status, active, synced_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            r.employeeId, r.name, r.email, r.department, r.title, r.manager, r.status, r.active ? 1 : 0, now);
    }

    public void update(HrRecord r, Timestamp now) {
        jdbc.update("UPDATE hr_employee SET name = ?, email = ?, department = ?, title = ?, manager_id = ?, status = ?,"
                + " active = ?, synced_at = ? WHERE employee_id = ?",
            r.name, r.email, r.department, r.title, r.manager, r.status, r.active ? 1 : 0, now, r.employeeId);
    }

    /** left the company: keep the row (history, foreign keys), mark it inactive */
    public void deactivate(String employeeId, Timestamp now) {
        jdbc.update("UPDATE hr_employee SET active = 0, synced_at = ? WHERE employee_id = ?", now, employeeId);
    }
}
