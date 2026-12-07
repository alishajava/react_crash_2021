package com.example.hr;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import javax.naming.InitialContext;
import javax.naming.NamingException;
import javax.servlet.http.HttpSession;
import javax.sql.DataSource;

/**
 * Reads the HR data that the sync scheduler copied into table hr_employee (see docs/hr-sync.md).
 * The SSO login only says WHO the user is (employeeId / email); department, title, manager come from this table.
 *
 * Tomcat: define a JNDI DataSource "jdbc/hr" in context.xml, then HrRepository.fromJndi("jdbc/hr").
 */
public class HrRepository {
    public static final String SESSION_HR = "HR_PROFILE";
    public static final String SESSION_HR_AT = "HR_PROFILE_AT";

    private final DataSource ds;

    public HrRepository(DataSource ds) { this.ds = ds; }

    public static HrRepository fromJndi(String name) throws NamingException {
        return new HrRepository((DataSource) new InitialContext().lookup("java:comp/env/" + name));
    }

    /** @return the employee row (keys: employeeId, name, email, department, title, manager, status, active) or null if not synced (yet). */
    public Map<String, String> find(String employeeId) throws SQLException {
        String sql = "SELECT employee_id, name, email, department, title, manager_id, status, active FROM hr_employee WHERE employee_id = ?";
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, employeeId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Map<String, String> m = new HashMap<String, String>();
                m.put("employeeId", rs.getString("employee_id"));
                m.put("name", rs.getString("name"));
                m.put("email", rs.getString("email"));
                m.put("department", rs.getString("department"));
                m.put("title", rs.getString("title"));
                m.put("manager", rs.getString("manager_id"));
                m.put("status", rs.getString("status"));
                m.put("active", rs.getInt("active") == 1 ? "true" : "false");
                return m;
            }
        }
    }

    /**
     * The profile of the SSO user, read once and kept in the session (so a page does not hit the database on every
     * request). Re-read after cacheMinutes so a sync (transfer, leaver) shows up. Returns null when the employee
     * is not in the table yet (new hire before the next sync): treat that as normal, not as an error.
     */
    public Map<String, String> forSession(HttpSession session, Map<String, String> ssoUser, long cacheMinutes) throws SQLException {
        Object at = session.getAttribute(SESSION_HR_AT);
        boolean fresh = at instanceof Long && System.currentTimeMillis() - ((Long) at).longValue() < cacheMinutes * 60000L;
        if (fresh) {
            @SuppressWarnings("unchecked")
            Map<String, String> cached = (Map<String, String>) session.getAttribute(SESSION_HR);
            return cached == null || cached.isEmpty() ? null : cached;
        }
        String id = ssoUser == null ? null : ssoUser.get("employeeId");
        Map<String, String> found = id == null || id.isEmpty() ? null : find(id);
        session.setAttribute(SESSION_HR, found == null ? new HashMap<String, String>() : found); // empty map = looked up, not found
        session.setAttribute(SESSION_HR_AT, Long.valueOf(System.currentTimeMillis()));
        return found;
    }
}
