package com.example.processbot.chat;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record ChatRequest(
        @Valid List<ChatTurn> history,
        @NotBlank @Size(max = 2000) String question) {

    public record ChatTurn(
            @NotBlank String role,
            @NotBlank @Size(max = 4000) String content) {
    }
}
