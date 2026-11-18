package com.example.processbot.llm;

import com.example.processbot.config.LlmProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Thin wrapper over the Anthropic Messages API (raw HTTP, no SDK dependency). */
@Component
public class AnthropicClient {

    private static final String API_VERSION = "2023-06-01";

    private final RestClient http;
    private final LlmProperties props;

    public AnthropicClient(RestClient.Builder builder, LlmProperties props) {
        this.props = props;
        this.http = builder.baseUrl(props.baseUrl()).build();
    }

    public JsonNode createMessage(String system, ArrayNode tools, ArrayNode messages) {
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        body.put("model", props.model());
        body.put("max_tokens", props.maxTokens());
        body.put("system", system);
        body.set("tools", tools);
        body.set("messages", messages);

        return http.post()
                .uri("/v1/messages")
                .header("x-api-key", props.apiKey())
                .header("anthropic-version", API_VERSION)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);
    }
}
