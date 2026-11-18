package com.example.processbot.chat;

import java.util.List;
import java.util.Map;

/**
 * answer:   short natural-language summary written by the LLM
 * criteria: the filters the bot applied, shown above the table so users can verify them
 * columns/rows: query results rendered as a table by the UI. Rows come from the database,
 *               never from the LLM text, so they cannot be hallucinated.
 */
public record ChatResponse(
        String answer,
        String criteria,
        List<String> columns,
        List<Map<String, Object>> rows) {
}
