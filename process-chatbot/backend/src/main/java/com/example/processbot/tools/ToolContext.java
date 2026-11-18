package com.example.processbot.tools;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Per-request holder for the last query result, so the UI can render it as a table. */
public class ToolContext {

    private String criteria = "";
    private List<Map<String, Object>> rows = List.of();

    public void setResult(String criteria, List<Map<String, Object>> rows) {
        this.criteria = criteria;
        this.rows = rows;
    }

    public String criteria() {
        return criteria;
    }

    public List<Map<String, Object>> rows() {
        return rows;
    }

    public List<String> columns() {
        return rows.isEmpty() ? List.of() : new ArrayList<>(rows.get(0).keySet());
    }
}
