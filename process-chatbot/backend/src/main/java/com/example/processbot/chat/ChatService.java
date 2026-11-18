package com.example.processbot.chat;

import com.example.processbot.config.LlmProperties;
import com.example.processbot.llm.AnthropicClient;
import com.example.processbot.tools.ProcessTools;
import com.example.processbot.tools.ToolContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/** Runs the tool-use loop: LLM asks for a tool, backend runs it, result goes back to the LLM. */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final int MAX_HISTORY_TURNS = 10;

    private static final String SYSTEM_PROMPT = """
            You answer questions about data process configurations (INPUT processes load data
            into BigQuery; OUTPUT processes export BigQuery data to files).

            Rules:
            - Always use a tool to look up process data. Never invent process names, formats or counts.
            - After the tools return, reply with one to three sentences: the count and any notable points.
              The UI already shows the matching rows as a table, so do not list every process.
            - If a search returns nothing, say so and suggest a different filter.
            - If the question is not about processes, say you can only answer questions about processes.
            """;

    private final AnthropicClient llm;
    private final ProcessTools tools;
    private final LlmProperties props;
    private final ObjectMapper mapper;

    public ChatService(AnthropicClient llm, ProcessTools tools, LlmProperties props, ObjectMapper mapper) {
        this.llm = llm;
        this.tools = tools;
        this.props = props;
        this.mapper = mapper;
    }

    public ChatResponse chat(List<ChatRequest.ChatTurn> history, String question) {
        ArrayNode messages = mapper.createArrayNode();
        addHistory(messages, history);
        messages.add(textMessage("user", question));

        ToolContext ctx = new ToolContext();
        for (int round = 0; round < props.maxToolRounds(); round++) {
            JsonNode response = llm.createMessage(SYSTEM_PROMPT, tools.definitions(), messages);
            ArrayNode content = (ArrayNode) response.path("content");

            ObjectNode assistantMessage = mapper.createObjectNode();
            assistantMessage.put("role", "assistant");
            assistantMessage.set("content", content);
            messages.add(assistantMessage);

            if (!"tool_use".equals(response.path("stop_reason").asText())) {
                return new ChatResponse(textOf(content), ctx.criteria(), ctx.columns(), ctx.rows());
            }
            messages.add(toolResultMessage(content, ctx));
        }
        return new ChatResponse(
                "I couldn't finish answering that. Please try a more specific question.",
                ctx.criteria(), ctx.columns(), ctx.rows());
    }

    /** Keeps the last few turns; the API requires the conversation to start with a user turn. */
    private void addHistory(ArrayNode messages, List<ChatRequest.ChatTurn> history) {
        if (history == null || history.isEmpty()) {
            return;
        }
        List<ChatRequest.ChatTurn> recent =
                history.subList(Math.max(0, history.size() - MAX_HISTORY_TURNS), history.size());
        for (ChatRequest.ChatTurn turn : recent) {
            boolean validRole = "user".equals(turn.role()) || "assistant".equals(turn.role());
            boolean canStart = !messages.isEmpty() || "user".equals(turn.role());
            if (validRole && canStart) {
                messages.add(textMessage(turn.role(), turn.content()));
            }
        }
    }

    private ObjectNode toolResultMessage(ArrayNode content, ToolContext ctx) {
        ArrayNode results = mapper.createArrayNode();
        for (JsonNode block : content) {
            if (!"tool_use".equals(block.path("type").asText())) {
                continue;
            }
            String name = block.path("name").asText();
            ObjectNode result = mapper.createObjectNode();
            result.put("type", "tool_result");
            result.put("tool_use_id", block.path("id").asText());
            try {
                result.put("content", tools.execute(name, block.path("input"), ctx));
            } catch (Exception e) {
                // Log details server-side; give the model only a generic message.
                log.warn("Tool {} failed: {}", name, e.getMessage());
                result.put("content", "Tool failed: " + e.getClass().getSimpleName()
                        + (e instanceof IllegalArgumentException ? " - " + e.getMessage() : ""));
                result.put("is_error", true);
            }
            results.add(result);
        }
        ObjectNode message = mapper.createObjectNode();
        message.put("role", "user");
        message.set("content", results);
        return message;
    }

    private ObjectNode textMessage(String role, String text) {
        ObjectNode message = mapper.createObjectNode();
        message.put("role", role);
        message.put("content", text);
        return message;
    }

    private static String textOf(ArrayNode content) {
        StringBuilder text = new StringBuilder();
        for (JsonNode block : content) {
            if ("text".equals(block.path("type").asText())) {
                text.append(block.path("text").asText());
            }
        }
        return text.toString().trim();
    }
}
