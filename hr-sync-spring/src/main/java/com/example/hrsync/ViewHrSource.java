package com.example.hrsync;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * View mode: SELECT the whole HR view through JDBC (Oracle, MSSQL, MySQL, PostgreSQL ... any driver).
 * Rows come back as case-insensitive maps, so Oracle's UPPER_CASE column names match field-map entries
 * in any case.
 */
public class ViewHrSource implements HrSource {
    // VIEW or SCHEMA.VIEW, letters/digits/_/$/# only: the name is put into SQL, so nothing else is allowed
    private static final Pattern SAFE = Pattern.compile("[A-Za-z_][A-Za-z0-9_$#]*(\\.[A-Za-z_][A-Za-z0-9_$#]*)?");
    private final String view;
    private final JdbcTemplate jdbc;

    public ViewHrSource(DataSource hrDb, String view, int queryTimeoutSeconds) {
        if (view == null || !SAFE.matcher(view).matches()) {
            throw new IllegalStateException("hr-sync.view.name must be a view name like HR_EMP_V or HRADM.HR_EMP_V");
        }
        this.view = view;
        this.jdbc = new JdbcTemplate(hrDb);
        this.jdbc.setQueryTimeout(queryTimeoutSeconds);
        this.jdbc.setFetchSize(1000);
    }

    @Override
    public List<Map<String, Object>> readAll() {
        return jdbc.queryForList("SELECT * FROM " + view);
    }

    @Override
    public String describe() {
        return "VIEW " + view;
    }
}
