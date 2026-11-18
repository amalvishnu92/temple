package com.example.processbot;

import com.example.processbot.chat.ChatResponse;
import com.example.processbot.chat.ChatService;
import com.example.processbot.llm.AnthropicClient;
import com.example.processbot.tools.ProcessTools;
import com.example.processbot.tools.ToolContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Needs the sample database running (docker compose up -d) because the tools run real SQL.
 * The Claude API is mocked, so no API key is needed.
 */
@SpringBootTest
class ChatServiceTest {

    @MockitoBean
    AnthropicClient llm;

    @Autowired
    ChatService chatService;

    @Autowired
    ProcessTools tools;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void toolLoopReturnsDelimitedOutputProcessesAsRows() throws Exception {
        JsonNode askForTool = mapper.readTree("""
                {"stop_reason":"tool_use","content":[
                  {"type":"tool_use","id":"t1","name":"search_processes",
                   "input":{"process_type":"OUTPUT","file_format":"DELIMITED"}}]}
                """);
        JsonNode finalAnswer = mapper.readTree("""
                {"stop_reason":"end_turn","content":[
                  {"type":"text","text":"Two OUTPUT processes are delimited."}]}
                """);
        when(llm.createMessage(anyString(), any(), any())).thenReturn(askForTool, finalAnswer);

        ChatResponse response = chatService.chat(List.of(), "list OUTPUT processes with delimited format");

        assertThat(response.answer()).isEqualTo("Two OUTPUT processes are delimited.");
        assertThat(response.criteria()).contains("file_format = DELIMITED");
        assertThat(response.rows()).extracting(r -> r.get("process_name"))
                .containsExactly("export_orders_csv", "export_orders_pipe");
    }

    @Test
    void upstreamLineageFindsFeedingInputProcess() throws Exception {
        ToolContext ctx = new ToolContext();
        tools.execute("get_process_lineage",
                mapper.readTree("{\"process_name\":\"export_orders_csv\",\"direction\":\"upstream\"}"), ctx);

        assertThat(ctx.rows()).extracting(r -> r.get("process_name")).containsExactly("load_orders_bq");
    }

    @Test
    void rejectsValuesOutsideTheAllowList() {
        assertThatThrownBy(() -> tools.execute("search_processes",
                mapper.readTree("{\"file_format\":\"'; DROP TABLE process; --\"}"), new ToolContext()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Allowed");
    }
}
