package com.example.processbot.tools;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The only operations the LLM can perform on the database. Each tool has fixed SQL;
 * user- or model-supplied values are bound as parameters, never concatenated.
 */
@Component
public class ProcessTools {

    private static final int MAX_ROWS = 50;
    private static final Set<String> PROCESS_TYPES = Set.of("INPUT", "OUTPUT");
    private static final Set<String> FILE_FORMATS = Set.of("DELIMITED", "FIXED_WIDTH", "JSON", "XML", "EXCEL");
    private static final Set<String> STATUSES = Set.of("ACTIVE", "INACTIVE");
    private static final Set<String> DIRECTIONS = Set.of("upstream", "downstream");

    private static final String DOWNSTREAM_SQL = """
            WITH RECURSIVE walk AS (
                SELECT l.target_process_id AS process_id, 1 AS depth
                FROM process_link l
                JOIN process s ON s.id = l.source_process_id
                WHERE LOWER(s.name) = LOWER(:name)
                UNION
                SELECT l.target_process_id, w.depth + 1
                FROM walk w
                JOIN process_link l ON l.source_process_id = w.process_id
                WHERE w.depth < 10
            )
            SELECT p.name AS process_name, p.process_type, MIN(w.depth) AS depth
            FROM walk w
            JOIN process p ON p.id = w.process_id
            GROUP BY p.name, p.process_type
            ORDER BY depth, process_name
            """;

    private static final String UPSTREAM_SQL = """
            WITH RECURSIVE walk AS (
                SELECT l.source_process_id AS process_id, 1 AS depth
                FROM process_link l
                JOIN process t ON t.id = l.target_process_id
                WHERE LOWER(t.name) = LOWER(:name)
                UNION
                SELECT l.source_process_id, w.depth + 1
                FROM walk w
                JOIN process_link l ON l.target_process_id = w.process_id
                WHERE w.depth < 10
            )
            SELECT p.name AS process_name, p.process_type, MIN(w.depth) AS depth
            FROM walk w
            JOIN process p ON p.id = w.process_id
            GROUP BY p.name, p.process_type
            ORDER BY depth, process_name
            """;

    private static final String DEFINITIONS_JSON = """
            [
              {
                "name": "search_processes",
                "description": "Search process configurations by type, file format, team, status or name. Use for questions like 'list OUTPUT processes', 'which exports are delimited', 'inactive processes of SALES'. Format synonyms: CSV, comma, pipe, tab or semicolon separated -> DELIMITED; fixed length, positional or flat-file layout -> FIXED_WIDTH. Omit parameters the user did not mention.",
                "input_schema": {
                  "type": "object",
                  "properties": {
                    "process_type": {"type": "string", "enum": ["INPUT", "OUTPUT"], "description": "INPUT loads data into BigQuery, OUTPUT exports data from BigQuery to files"},
                    "file_format": {"type": "string", "enum": ["DELIMITED", "FIXED_WIDTH", "JSON", "XML", "EXCEL"], "description": "Output file format. Only applies to OUTPUT processes"},
                    "team": {"type": "string", "description": "Owning team, for example SALES, CRM or FINANCE"},
                    "status": {"type": "string", "enum": ["ACTIVE", "INACTIVE"]},
                    "name_contains": {"type": "string", "description": "Part of the process name"}
                  }
                }
              },
              {
                "name": "get_process_lineage",
                "description": "Find processes linked to a given process. Use direction 'upstream' for what feeds this process, 'downstream' for what this process feeds. Results are ordered by distance (depth 1 = directly linked).",
                "input_schema": {
                  "type": "object",
                  "properties": {
                    "process_name": {"type": "string", "description": "Exact or case-insensitive process name"},
                    "direction": {"type": "string", "enum": ["upstream", "downstream"], "description": "Defaults to downstream"}
                  },
                  "required": ["process_name"]
                }
              },
              {
                "name": "get_process_details",
                "description": "Get the full configuration of one process: BigQuery table for INPUT processes, file format, delimiter and destination for OUTPUT processes, and the field layout of OUTPUT processes.",
                "input_schema": {
                  "type": "object",
                  "properties": {
                    "process_name": {"type": "string", "description": "Exact or case-insensitive process name"}
                  },
                  "required": ["process_name"]
                }
              }
            ]
            """;

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;
    private final ArrayNode definitions;

    public ProcessTools(JdbcClient jdbc, ObjectMapper mapper) throws JsonProcessingException {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.definitions = (ArrayNode) mapper.readTree(DEFINITIONS_JSON);
    }

    public ArrayNode definitions() {
        return definitions.deepCopy();
    }

    public String execute(String toolName, JsonNode input, ToolContext ctx) throws JsonProcessingException {
        return switch (toolName) {
            case "search_processes" -> searchProcesses(input, ctx);
            case "get_process_lineage" -> lineage(input, ctx);
            case "get_process_details" -> details(input);
            default -> throw new IllegalArgumentException("Unknown tool: " + toolName);
        };
    }

    private String searchProcesses(JsonNode input, ToolContext ctx) throws JsonProcessingException {
        StringBuilder sql = new StringBuilder("""
                SELECT process_name, process_type, team, status, file_format, delimiter,
                       bq_table, last_run_status, last_run_at
                FROM v_process_summary
                WHERE 1 = 1
                """);
        Map<String, Object> params = new LinkedHashMap<>();
        List<String> criteria = new ArrayList<>();

        String type = allowed(input, "process_type", PROCESS_TYPES);
        if (type != null) {
            sql.append(" AND process_type = :process_type");
            params.put("process_type", type);
            criteria.add("process_type = " + type);
        }
        String format = allowed(input, "file_format", FILE_FORMATS);
        if (format != null) {
            sql.append(" AND file_format = :file_format");
            params.put("file_format", format);
            criteria.add("file_format = " + format);
        }
        String team = text(input, "team");
        if (team != null) {
            sql.append(" AND UPPER(team) = UPPER(:team)");
            params.put("team", team);
            criteria.add("team = " + team);
        }
        String status = allowed(input, "status", STATUSES);
        if (status != null) {
            sql.append(" AND status = :status");
            params.put("status", status);
            criteria.add("status = " + status);
        }
        String nameContains = text(input, "name_contains");
        if (nameContains != null) {
            sql.append(" AND LOWER(process_name) LIKE :name_pattern");
            params.put("name_pattern", "%" + nameContains.toLowerCase() + "%");
            criteria.add("name contains '" + nameContains + "'");
        }
        sql.append(" ORDER BY process_type, process_name LIMIT ").append(MAX_ROWS);

        List<Map<String, Object>> rows = query(sql.toString(), params);
        String description = criteria.isEmpty() ? "all processes" : String.join(", ", criteria);
        ctx.setResult(description, rows);
        return mapper.writeValueAsString(rows);
    }

    private String lineage(JsonNode input, ToolContext ctx) throws JsonProcessingException {
        String name = requiredText(input, "process_name");
        String direction = allowed(input, "direction", DIRECTIONS);
        if (direction == null) {
            direction = "downstream";
        }
        String sql = "downstream".equals(direction) ? DOWNSTREAM_SQL : UPSTREAM_SQL;
        List<Map<String, Object>> rows = query(sql, Map.of("name", name));
        ctx.setResult(direction + " of " + name, rows);
        return mapper.writeValueAsString(rows);
    }

    private String details(JsonNode input) throws JsonProcessingException {
        String name = requiredText(input, "process_name");
        List<Map<String, Object>> summary = query("""
                SELECT * FROM v_process_summary WHERE LOWER(process_name) = LOWER(:name)
                """, Map.of("name", name));
        if (summary.isEmpty()) {
            return "No process found with name " + name;
        }
        List<Map<String, Object>> layout = query("""
                SELECT f.position, f.column_name, f.data_type, f.field_length
                FROM output_layout_field f
                JOIN process p ON p.id = f.process_id
                WHERE LOWER(p.name) = LOWER(:name)
                ORDER BY f.position
                """, Map.of("name", name));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary.get(0));
        result.put("layout_fields", layout);
        return mapper.writeValueAsString(result);
    }

    private List<Map<String, Object>> query(String sql, Map<String, Object> params) {
        JdbcClient.StatementSpec spec = jdbc.sql(sql);
        for (Map.Entry<String, Object> e : params.entrySet()) {
            spec = spec.param(e.getKey(), e.getValue());
        }
        return spec.query().listOfRows();
    }

    private static String text(JsonNode input, String field) {
        JsonNode node = input.get(field);
        if (node == null || node.isNull() || node.asText().isBlank()) {
            return null;
        }
        return node.asText().trim();
    }

    private static String requiredText(JsonNode input, String field) {
        String value = text(input, field);
        if (value == null) {
            throw new IllegalArgumentException("Missing required parameter: " + field);
        }
        return value;
    }

    /** Returns the value only if it is in the allow-list; rejects anything else. */
    private static String allowed(JsonNode input, String field, Set<String> allowedValues) {
        String value = text(input, field);
        if (value == null) {
            return null;
        }
        String upper = value.toUpperCase();
        String candidate = allowedValues.stream()
                .filter(a -> a.equalsIgnoreCase(upper))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Invalid value '" + value + "' for " + field + ". Allowed: " + allowedValues));
        return candidate;
    }
}
