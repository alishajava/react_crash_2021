package com.example.hrsync;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Source row -> HrRecord using hr-sync.field-map. Same rules for REST and view. */
public class HrMapper {
    static final String[] FIELDS = {"employeeId", "name", "email", "department", "title", "manager", "status"};
    private final Map<String, String> map = new HashMap<>();
    private final List<String> activeValues;

    public HrMapper(Map<String, String> fieldMap, List<String> activeValues) {
        for (String f : FIELDS) map.put(f, f);
        if (fieldMap != null) map.putAll(fieldMap);
        this.activeValues = activeValues;
    }

    /** null when the row has no employee id (the key is mandatory) */
    public HrRecord toRecord(Map<String, Object> row) {
        HrRecord r = new HrRecord();
        r.employeeId = value(row, map.get("employeeId"));
        if (r.employeeId == null) return null;
        r.name = value(row, map.get("name"));
        r.email = value(row, map.get("email"));
        r.department = value(row, map.get("department"));
        r.title = value(row, map.get("title"));
        r.manager = value(row, map.get("manager"));
        r.status = value(row, map.get("status"));
        r.active = activeValues == null || activeValues.isEmpty() || activeValues.contains(r.status);
        return r;
    }

    /** dot path ("dept.name") into nested maps; view rows are flat and case-insensitive */
    @SuppressWarnings("unchecked")
    static String value(Map<String, Object> row, String path) {
        Object cur = row;
        for (String k : path.split("\\.")) {
            if (!(cur instanceof Map)) return null;
            cur = ((Map<String, Object>) cur).get(k);
        }
        if (cur == null) return null;
        String s = String.valueOf(cur).trim();
        return s.isEmpty() ? null : s;
    }

    static JsonNode path(JsonNode node, String path) {
        if (path == null || path.isEmpty()) return node;
        JsonNode cur = node;
        for (String k : path.split("\\.")) {
            if (cur == null) return null;
            cur = cur.get(k);
        }
        return cur;
    }
}
