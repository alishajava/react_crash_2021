package com.example.hrsync;

import java.util.List;
import java.util.Map;

/** Where employees come from. Each row is field name -> value (REST: JSON object, view: one row). */
public interface HrSource {
    List<Map<String, Object>> readAll() throws Exception;
    String describe();
}
